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
 * Immutable snapshot of the service state and all diagnostic indicators
 * at a specific point in time. Used for debugging, test assertions,
 * and correlation with host app's alert sound diagnostics.
 */
public class DiagnosticSnapshot {

    private final ServiceState state;
    private final boolean foregroundStarted;
    private final boolean wakeLockHeld;
    private final boolean isBind;
    private final boolean inBackground;
    private final boolean isDisabled;
    private final long timestampMs;
    private final long lastTransitionTimestampMs;
    private final int transitionCount;
    private final ServiceStateManager.TransitionRecord[] recentTransitions;

    DiagnosticSnapshot(ServiceState state,
                       boolean foregroundStarted,
                       boolean wakeLockHeld,
                       boolean isBind,
                       boolean inBackground,
                       boolean isDisabled,
                       long timestampMs,
                       long lastTransitionTimestampMs,
                       int transitionCount,
                       ServiceStateManager.TransitionRecord[] recentTransitions)
    {
        this.state                   = state;
        this.foregroundStarted       = foregroundStarted;
        this.wakeLockHeld            = wakeLockHeld;
        this.isBind                  = isBind;
        this.inBackground            = inBackground;
        this.isDisabled              = isDisabled;
        this.timestampMs             = timestampMs;
        this.lastTransitionTimestampMs = lastTransitionTimestampMs;
        this.transitionCount         = transitionCount;
        this.recentTransitions       = recentTransitions;
    }

    public ServiceState getState() {
        return state;
    }

    public boolean isForegroundStarted() {
        return foregroundStarted;
    }

    public boolean isWakeLockHeld() {
        return wakeLockHeld;
    }

    public boolean isBind() {
        return isBind;
    }

    public boolean isInBackground() {
        return inBackground;
    }

    public boolean isDisabled() {
        return isDisabled;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    public long getLastTransitionTimestampMs() {
        return lastTransitionTimestampMs;
    }

    public int getTransitionCount() {
        return transitionCount;
    }

    public ServiceStateManager.TransitionRecord[] getRecentTransitions() {
        return recentTransitions;
    }

    /**
     * Returns true if the service is genuinely running with full foreground
     * protection — not just a residual notification.
     */
    public boolean isServiceGenuinelyRunning() {
        return state == ServiceState.RUNNING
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
        if (state != ServiceState.RUNNING) {
            sb.append("state=").append(state);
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

    @Override
    public String toString() {
        return "DiagnosticSnapshot{"
                + "state=" + state
                + ", foregroundStarted=" + foregroundStarted
                + ", wakeLockHeld=" + wakeLockHeld
                + ", isBind=" + isBind
                + ", inBackground=" + inBackground
                + ", isDisabled=" + isDisabled
                + ", transitionCount=" + transitionCount
                + ", genuinelyRunning=" + isServiceGenuinelyRunning()
                + '}';
    }
}
