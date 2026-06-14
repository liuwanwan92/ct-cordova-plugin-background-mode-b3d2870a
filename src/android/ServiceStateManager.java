/*
 Copyright 2013 Sebastián Katzer

 Licensed to the Apache Software Foundation (ASF) under one
 or more contributor license agreements.  See the NOTICE file
 distributed with this work for additional information
 regarding copyright ownership.  The ASF licenses this file
 to you under the Apache License, Version 2.0 (the
 "License"); you may not use this file except in compliance
 with the License.  You may obtain a copy of the License at

 http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing,
 software distributed under the License is distributed on an
 "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 KIND, either express or implied.  See the License for the
 specific language governing permissions and limitations
 under the License.
 */

package de.appplant.cordova.plugin.background;

/**
 * Central state manager for the foreground service lifecycle.
 * Maintains a single ServiceState enum as the source of truth,
 * replacing the scattered boolean flags (isBind, inBackground, isDisabled)
 * that could disagree and produce "notification residual" bugs.
 *
 * Key capability: {@link #isServiceGenuinelyRunning()} cross-checks
 * state + foreground flag + wakelock flag — all three must be true
 * for the service to be considered genuinely running.
 *
 * Also maintains a 32-entry ring buffer of state transitions for
 * diagnostic analysis and test assertions.
 */
public class ServiceStateManager {

    /** Maximum number of transition records retained. */
    private static final int RING_BUFFER_SIZE = 32;

    private static ServiceStateManager instance;

    /** Current service state. Volatile for thread-safe reads. */
    private volatile ServiceState currentState = ServiceState.IDLE;

    /** Whether startForeground() has been successfully called. */
    private volatile boolean foregroundStarted = false;

    /** Whether the partial wake lock is currently held. */
    private volatile boolean wakeLockHeld = false;

    /** Mirrors BackgroundMode.isBind for cross-checking. */
    private volatile boolean isBind = false;

    /** Mirrors BackgroundMode.inBackground. */
    private volatile boolean inBackground = false;

    /** Mirrors BackgroundMode.isDisabled. */
    private volatile boolean isDisabled = true;

    /** Total number of transitions since creation. */
    private volatile int transitionCount = 0;

    /** Timestamp of the last state transition. */
    private volatile long lastTransitionTimestampMs = 0;

    /** Ring buffer of transition records. */
    private final TransitionRecord[] ringBuffer = new TransitionRecord[RING_BUFFER_SIZE];
    private int ringBufferIndex = 0;
    private int ringBufferCount = 0;

    /**
     * Immutable record of a single state transition.
     */
    public static class TransitionRecord {
        private final long timestampMs;
        private final ServiceState fromState;
        private final ServiceState toState;
        private final String reason;

        public TransitionRecord(long timestampMs, ServiceState fromState,
                                ServiceState toState, String reason)
        {
            this.timestampMs = timestampMs;
            this.fromState   = fromState;
            this.toState     = toState;
            this.reason      = reason;
        }

        public long getTimestampMs() { return timestampMs; }
        public ServiceState getFromState() { return fromState; }
        public ServiceState getToState() { return toState; }
        public String getReason() { return reason; }

        @Override
        public String toString() {
            return fromState + " -> " + toState
                    + " (" + reason + ") at " + timestampMs;
        }
    }

    private ServiceStateManager() {}

    /**
     * Returns the singleton instance.
     */
    public static synchronized ServiceStateManager getInstance() {
        if (instance == null) {
            instance = new ServiceStateManager();
        }
        return instance;
    }

    /**
     * Resets the singleton (for testing).
     */
    public static synchronized void reset() {
        instance = null;
    }

    /**
     * Transitions to a new state and records the transition.
     *
     * @param newState The target state
     * @param reason   Human-readable reason for the transition
     */
    public synchronized void transition(ServiceState newState, String reason) {
        ServiceState oldState = this.currentState;
        long now = System.currentTimeMillis();

        TransitionRecord record = new TransitionRecord(now, oldState, newState, reason);

        ringBuffer[ringBufferIndex] = record;
        ringBufferIndex = (ringBufferIndex + 1) % RING_BUFFER_SIZE;
        if (ringBufferCount < RING_BUFFER_SIZE) {
            ringBufferCount++;
        }

        this.currentState = newState;
        this.lastTransitionTimestampMs = now;
        this.transitionCount++;

        DiagnosticLogger.log("state_transition",
                "from=" + oldState + " to=" + newState
                + " reason=" + reason);
    }

    /**
     * Returns the current service state.
     */
    public ServiceState getCurrentState() {
        return currentState;
    }

    /**
     * Returns true if the service is genuinely running with full foreground
     * protection. This is the key method that distinguishes "service actually
     * running" from "notification residual".
     *
     * All three conditions must be true:
     * 1. currentState == RUNNING
     * 2. foregroundStarted == true (startForeground was called)
     * 3. wakeLockHeld == true (wakelock is acquired)
     */
    public boolean isServiceGenuinelyRunning() {
        return currentState == ServiceState.RUNNING
                && foregroundStarted
                && wakeLockHeld;
    }

    /**
     * Returns a human-readable description of why the service is NOT
     * genuinely running, or null if it is.
     */
    public String getNotRunningReason() {
        if (isServiceGenuinelyRunning()) return null;

        StringBuilder sb = new StringBuilder();
        if (currentState != ServiceState.RUNNING) {
            sb.append("state=").append(currentState);
        }
        if (!foregroundStarted) {
            if (sb.length() > 0) sb.append(", ");
            sb.append("foregroundStarted=false");
        }
        if (!wakeLockHeld) {
            if (sb.length() > 0) sb.append(", ");
            sb.append("wakeLockHeld=false");
        }
        return sb.toString();
    }

    // --- Flag setters (called by ForegroundService and BackgroundMode) ---

    public void setForegroundStarted(boolean foregroundStarted) {
        this.foregroundStarted = foregroundStarted;
    }

    public void setWakeLockHeld(boolean wakeLockHeld) {
        this.wakeLockHeld = wakeLockHeld;
    }

    public void setBind(boolean isBind) {
        this.isBind = isBind;
    }

    public void setInBackground(boolean inBackground) {
        this.inBackground = inBackground;
    }

    public void setDisabled(boolean isDisabled) {
        this.isDisabled = isDisabled;
    }

    // --- Flag getters ---

    public boolean isForegroundStarted() { return foregroundStarted; }
    public boolean isWakeLockHeld() { return wakeLockHeld; }
    public boolean isBind() { return isBind; }
    public boolean isInBackground() { return inBackground; }
    public boolean isDisabled() { return isDisabled; }
    public int getTransitionCount() { return transitionCount; }
    public long getLastTransitionTimestampMs() { return lastTransitionTimestampMs; }

    /**
     * Returns a snapshot of recent transition records in chronological order.
     */
    public synchronized TransitionRecord[] getTransitionHistory() {
        TransitionRecord[] result = new TransitionRecord[ringBufferCount];
        for (int i = 0; i < ringBufferCount; i++) {
            int idx = (ringBufferIndex - ringBufferCount + i + RING_BUFFER_SIZE) % RING_BUFFER_SIZE;
            result[i] = ringBuffer[idx];
        }
        return result;
    }

    /**
     * Creates an immutable diagnostic snapshot of the current state.
     */
    public DiagnosticSnapshot getDiagnosticSnapshot() {
        long now = System.currentTimeMillis();
        TransitionRecord[] history = getTransitionHistory();

        return new DiagnosticSnapshot(
                currentState,
                foregroundStarted,
                wakeLockHeld,
                isBind,
                inBackground,
                isDisabled,
                now,
                lastTransitionTimestampMs,
                transitionCount,
                history
        );
    }
}
