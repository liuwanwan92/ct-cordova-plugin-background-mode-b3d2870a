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
 * Pure state machine for the background-mode plugin.
 *
 * <p>Contains all state-transition logic with <b>zero Android
 * dependencies</b> so it can be exhaustively tested with plain JUnit.
 * The bridge class ({@link BackgroundMode}) delegates every decision
 * to this class and only performs the Android-side effects that the
 * returned {@link Result} prescribes.</p>
 *
 * <h3>Key invariants maintained</h3>
 * <ul>
 *   <li>ACTIVATE and DEACTIVATE events are always properly paired —
 *       tracked by the {@code isActive} flag so a DEACTIVATE is never
 *       emitted without a preceding ACTIVATE, and vice-versa.</li>
 *   <li>A monotonic {@code bindGeneration} counter invalidates stale
 *       asynchronous {@code onServiceConnected} callbacks that arrive
 *       after the user has already disabled or re-enabled the plugin.</li>
 *   <li>{@code isBind} is only set when a bind attempt actually
 *       succeeds, preventing the original bug where a failed
 *       {@code bindService} call would permanently block future
 *       service starts.</li>
 * </ul>
 */
class BackgroundModeStateMachine {

    /**
     * Prescribes what the bridge should do after a state transition.
     * All boolean flags default to {@code false} (do nothing).
     */
    static class Result {
        /** Bind the foreground service to the activity. */
        boolean doStartService;
        /** Unbind and stop the foreground service. */
        boolean doStopService;
        /** Fire the ACTIVATE event to JS. */
        boolean fireActivate;
        /** Fire the DEACTIVATE event to JS. */
        boolean fireDeactivate;
        /** Fire a FAILURE event to JS. */
        boolean fireFailure;
        /** Human-readable failure detail (set when {@link #fireFailure} is true). */
        String failureMessage;
    }

    // ── state fields ────────────────────────────────────────────────

    /** Whether the app is currently in the background (set by lifecycle). */
    private boolean inBackground;

    /** Whether the plugin is disabled (inverse of JS-side _isEnabled). */
    private boolean isDisabled = true;

    /** Whether the foreground service is currently bound. */
    private boolean isBind;

    /**
     * Whether an ACTIVATE event has been emitted and no matching
     * DEACTIVATE has been emitted yet.  Guarantees event pairing.
     */
    private boolean isActive;

    /**
     * Monotonic counter incremented on every bind attempt and on
     * every unbind.  A {@link #onServiceConnected} callback whose
     * captured generation does not equal the current value is stale
     * and must be ignored.
     */
    private int bindGeneration;

    // ── state queries ───────────────────────────────────────────────

    boolean isInBackground()   { return inBackground; }
    boolean isDisabled()       { return isDisabled; }
    boolean isServiceBound()   { return isBind; }
    boolean isActive()         { return isActive; }
    int     getBindGeneration(){ return bindGeneration; }

    // ── enable / disable ────────────────────────────────────────────

    /**
     * Enable background mode.  If the app is already in the
     * background, immediately attempt to start the service.
     */
    Result enable() {
        isDisabled = false;

        if (inBackground) {
            return doStartService();
        }

        return new Result();
    }

    /**
     * Disable background mode.  Stops the service if it is bound or
     * if a bind attempt is pending (generation is bumped so any
     * in-flight {@code onServiceConnected} will be discarded).
     */
    Result disable() {
        Result r = doStopService();
        isDisabled = true;
        return r;
    }

    // ── lifecycle ───────────────────────────────────────────────────

    /**
     * App moved to background.  Starts the service if enabled.
     */
    Result pause() {
        inBackground = true;

        if (!isDisabled) {
            return doStartService();
        }

        return new Result();
    }

    /**
     * App returned to foreground.  Always stops the service.
     */
    Result resume() {
        inBackground = false;
        return doStopService();
    }

    // ── async binding callbacks ─────────────────────────────────────

    /**
     * Called when {@code ServiceConnection.onServiceConnected} fires.
     *
     * @param generation the {@link #bindGeneration} value that was
     *                   captured at the time {@code bindService} was
     *                   called — must match the current value for
     *                   the callback to be considered valid.
     * @return result prescribing ACTIVATE (if valid) or nothing (if stale).
     */
    Result onServiceConnected(int generation) {
        Result r = new Result();

        if (generation != bindGeneration) {
            // Stale callback from a superseded bind attempt.
            return r;
        }

        if (isDisabled) {
            // Plugin was disabled while binding was in flight.
            return r;
        }

        isBind = true;

        if (!isActive) {
            isActive = true;
            r.fireActivate = true;
        }

        return r;
    }

    /**
     * Called when {@code ServiceConnection.onServiceDisconnected} fires.
     * Resets the bind flag; the active flag is left as-is because the
     * service may reconnect (e.g. process death is handled elsewhere).
     */
    Result onServiceDisconnected() {
        Result r = new Result();

        if (isBind) {
            isBind = false;
            r.fireFailure  = true;
            r.failureMessage = "service disconnected";
        }

        return r;
    }

    // ── failure / reset helpers ─────────────────────────────────────

    /**
     * Called when {@code bindService} returns {@code false} or throws.
     * Clears the bind flag so the next start attempt is not blocked.
     */
    Result onBindFailure(String message) {
        Result r = new Result();

        if (isBind) {
            isBind = false;
        }

        r.fireFailure    = true;
        r.failureMessage = message;
        return r;
    }

    /**
     * Hard-reset all transient state.  Called from {@code onDestroy}.
     */
    Result resetAll() {
        Result r = new Result();

        if (isBind) {
            r.doStopService = true;
        }

        isBind       = false;
        isActive     = false;
        isDisabled   = true;
        inBackground = false;
        bindGeneration++;

        return r;
    }

    // ── internal transition helpers ─────────────────────────────────

    /**
     * Attempt to start (bind) the service.
     * No-ops if disabled, already bound, or already logically active
     * with a pending bind.
     */
    private Result doStartService() {
        Result r = new Result();

        if (isDisabled || isBind) {
            return r;
        }

        // If we are logically active but not yet bound, a previous
        // bind is still in flight — do not start a second one.
        if (isActive) {
            return r;
        }

        bindGeneration++;
        r.doStartService = true;

        return r;
    }

    /**
     * Attempt to stop (unbind) the service.
     * Always bumps the generation counter so that any in-flight
     * {@code onServiceConnected} callback is invalidated.
     */
    private Result doStopService() {
        Result r = new Result();

        // Bump generation even if nothing is currently bound, so that
        // a bind attempt that is still in flight gets invalidated.
        bindGeneration++;

        if (isBind) {
            r.doStopService = true;
            isBind = false;
        }

        if (isActive) {
            r.fireDeactivate = true;
            isActive = false;
        }

        return r;
    }
}
