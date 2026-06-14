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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Decides whether the foreground service should be bound and which events have
 * to be sent back to the web view, based on four inputs: enabled/disabled,
 * foreground/background, and the (asynchronous) result of the bind/unbind
 * operations.
 *
 * <p>This class deliberately carries <strong>no Android dependencies</strong>
 * so the whole decision logic can be unit-tested on a plain JVM. The Android
 * side ({@link BackgroundMode}) is a thin adapter that executes the
 * {@link Effect}s returned here and feeds the operation results back in.
 *
 * <p>Design:
 * <ul>
 *   <li><b>Reconciliation.</b> Every input mutates a flag and then calls
 *       {@link #reconcile()}, which compares the desired state
 *       ({@code enabled && inBackground}) against the actual state
 *       ({@code bound}) and emits the single effect needed to move closer.
 *       In-flight guards prevent a second bind/unbind from being scheduled
 *       while one is still pending, which is what makes rapid toggling safe.</li>
 *   <li><b>Atomic decisions.</b> All public methods are {@code synchronized},
 *       so a state change driven from the WebCore thread (enable/disable) can
 *       never interleave half-way with one driven from the main thread
 *       (onPause/onResume). The effects themselves run outside the lock in the
 *       adapter; their results are fed back through {@link #onStartResult} /
 *       {@link #onStopResult}, again under the lock.</li>
 *   <li><b>Events follow results.</b> {@code activate}/{@code deactivate} are
 *       only emitted once the underlying bind/unbind is known to have
 *       succeeded, so the active state reported to JS never gets ahead of
 *       reality.</li>
 *   <li><b>Diagnostics.</b> A bounded transition log records every decision so
 *       a wedged sequence shows exactly which step it stopped on.</li>
 * </ul>
 *
 * Invariant (holds whenever {@link #isQuiescent()} is true): {@code bound ==
 * (enabled && inBackground)} and the last active value reported to JS equals
 * {@code bound}.
 */
final class BackgroundModeState {

    /** Plugin namespace on the JS side. */
    static final String JS_NAMESPACE = "cordova.plugins.backgroundMode";

    /** Max number of entries kept in the transition log. */
    private static final int LOG_CAPACITY = 64;

    /**
     * Side effects the adapter has to perform. START/STOP map to
     * bind+startService / unbind+stopService; STOP_SILENT undoes a bind that is
     * no longer wanted without emitting an event; the FIRE_* effects send the
     * matching event back to the web view.
     */
    enum Effect { START, STOP, STOP_SILENT, FIRE_ACTIVATE, FIRE_DEACTIVATE, FIRE_FAILURE }

    // Desired-state inputs
    private boolean enabled      = false;
    private boolean inBackground = false;

    // Actual state
    private boolean bound         = false;
    private boolean startInFlight = false;
    private boolean stopInFlight  = false;

    // Last active value handed to JS (mirror of cordova...._setActive)
    private boolean lastReportedActive = false;

    // Last error seen on a failed bind/unbind or a lost service
    private String lastError = null;

    // Bounded, ordered trail of every transition for diagnostics
    private final Deque<String> log = new ArrayDeque<String>();

    // ───────────────────────────── inputs ──────────────────────────────────

    /** The plugin was enabled or disabled from JS. */
    synchronized List<Effect> setEnabled(boolean value) {
        enabled = value;
        List<Effect> fx = reconcile();
        record("setEnabled(" + value + ")", fx);
        return fx;
    }

    /** The activity moved to the background (onPause). */
    synchronized List<Effect> enterBackground() {
        inBackground = true;
        List<Effect> fx = reconcile();
        record("enterBackground", fx);
        return fx;
    }

    /** The activity moved to the foreground (onResume). */
    synchronized List<Effect> enterForeground() {
        inBackground = false;
        List<Effect> fx = reconcile();
        record("enterForeground", fx);
        return fx;
    }

    // ───────────────────────── operation results ───────────────────────────

    /**
     * Result of a START effect (bind + startService).
     *
     * @param ok  whether the bind/startService completed without throwing
     * @param err the error message when {@code ok} is false
     */
    synchronized List<Effect> onStartResult(boolean ok, String err) {
        startInFlight = false;
        List<Effect> fx;

        if (ok) {
            bound = true;
            if (enabled && inBackground) {
                fx = one(Effect.FIRE_ACTIVATE);
                lastReportedActive = true;
            } else {
                // We bound but the user disabled / returned to foreground while
                // the bind was in flight. Undo silently — never report an
                // "activated" state that no longer holds.
                stopInFlight = true;
                fx = one(Effect.STOP_SILENT);
            }
        } else {
            // Bind failed: keep bound=false so the next lifecycle/enable event
            // can retry. No auto-retry here to avoid spinning on a hard failure.
            bound = false;
            lastError = err;
            fx = one(Effect.FIRE_FAILURE);
            lastReportedActive = false;
        }

        record("onStartResult(ok=" + ok + (err != null ? ", err=" + err : "") + ")", fx);
        return fx;
    }

    /**
     * Result of a STOP / STOP_SILENT effect (unbind + stopService).
     *
     * @param ok         whether the unbind/stopService completed without throwing
     * @param err        the error message when {@code ok} is false
     * @param fireEvents true for a normal STOP (emit deactivate/failure), false
     *                   for the silent undo of a stale bind
     */
    synchronized List<Effect> onStopResult(boolean ok, String err, boolean fireEvents) {
        stopInFlight = false;
        // The unbind was attempted; treat the service as gone either way so a
        // failed unbind can never wedge the state at bound=true.
        bound = false;

        List<Effect> fx = new ArrayList<Effect>();
        if (fireEvents) {
            if (ok) {
                fx.add(Effect.FIRE_DEACTIVATE);
            } else {
                lastError = err;
                fx.add(Effect.FIRE_FAILURE);
            }
            lastReportedActive = false;
        }

        // Conditions may have changed during the unbind (e.g. the app went back
        // to the background) — reconcile so a re-bind is scheduled if needed.
        fx.addAll(reconcile());

        record("onStopResult(ok=" + ok + ", fireEvents=" + fireEvents
                + (err != null ? ", err=" + err : "") + ")", fx);
        return fx;
    }

    /**
     * The bound service died unexpectedly (onServiceDisconnected). Reflect that
     * the service is gone and re-bind if it is still wanted.
     */
    synchronized List<Effect> onServiceLost() {
        bound = false;
        lastError = "service disconnected";

        List<Effect> fx = new ArrayList<Effect>();
        fx.add(Effect.FIRE_FAILURE);
        lastReportedActive = false;
        fx.addAll(reconcile());

        record("onServiceLost", fx);
        return fx;
    }

    // ─────────────────────────── core decision ─────────────────────────────

    /**
     * Emit the single effect that moves the actual state one step toward the
     * desired state. Caller must hold the monitor.
     */
    private List<Effect> reconcile() {
        boolean desired = enabled && inBackground;

        if (desired && !bound && !startInFlight) {
            startInFlight = true;
            return one(Effect.START);
        }

        if (!desired && bound && !stopInFlight) {
            stopInFlight = true;
            return one(Effect.STOP);
        }

        return new ArrayList<Effect>();
    }

    // ─────────────────────────── JS event string ───────────────────────────

    /**
     * Builds the JavaScript that is loaded into the web view for one event.
     * Kept byte-for-byte identical to the original inline string so existing
     * behaviour is preserved, and exposed here so it can be asserted on a plain
     * JVM. The {@code active} flag is part of the same string as the event, so
     * the active state reported to JS always travels together with the event.
     *
     * @param event  event name, e.g. {@code "activate"}
     * @param active value passed to {@code _setActive}
     * @param params already-JS-ready argument string ({@code "null"} or a
     *               quoted literal); pass {@code null} to emit the literal
     *               {@code null}
     */
    static String buildEventJs(String event, boolean active, String params) {
        return JS_NAMESPACE + "._setActive(" + active + ")"
                + ";" + JS_NAMESPACE + ".on('" + event + "', " + params + ")"
                + ";" + JS_NAMESPACE + ".fireEvent('" + event + "'," + params + ");";
    }

    /**
     * Wraps a raw string as a safe single-quoted JS string literal. A null
     * value becomes {@code 'null'} (matching the previous behaviour); quotes,
     * backslashes and newlines are escaped so a message cannot break the JS.
     */
    static String jsString(String raw) {
        String s = (raw == null) ? "null" : raw;
        s = s.replace("\\", "\\\\")
             .replace("'", "\\'")
             .replace("\r", "\\r")
             .replace("\n", "\\n");
        return "'" + s + "'";
    }

    // ───────────────────────────── accessors ───────────────────────────────

    synchronized boolean isEnabled()            { return enabled; }
    synchronized boolean isInBackground()        { return inBackground; }
    synchronized boolean isBound()               { return bound; }
    synchronized boolean wasLastReportedActive() { return lastReportedActive; }
    synchronized String  getLastError()          { return lastError; }

    /** True when no bind/unbind is pending, i.e. the state has settled. */
    synchronized boolean isQuiescent() {
        return !startInFlight && !stopInFlight;
    }

    /** Snapshot of the transition log, oldest first. */
    synchronized List<String> getTransitionLog() {
        return new ArrayList<String>(log);
    }

    /** The transition log as a single newline-joined string for logcat. */
    synchronized String dumpDiagnostics() {
        StringBuilder sb = new StringBuilder("BackgroundModeState[")
                .append("enabled=").append(enabled)
                .append(" inBackground=").append(inBackground)
                .append(" bound=").append(bound)
                .append(" startInFlight=").append(startInFlight)
                .append(" stopInFlight=").append(stopInFlight)
                .append(" lastReportedActive=").append(lastReportedActive)
                .append(" lastError=").append(lastError)
                .append("]\n");
        for (String line : log) {
            sb.append("  ").append(line).append('\n');
        }
        return sb.toString();
    }

    // ───────────────────────────── internals ───────────────────────────────

    private static List<Effect> one(Effect e) {
        List<Effect> list = new ArrayList<Effect>(1);
        list.add(e);
        return list;
    }

    /** Append one bounded, human-readable line to the transition log. */
    private void record(String input, List<Effect> fx) {
        String line = input
                + " [enabled=" + enabled
                + " inBackground=" + inBackground
                + " bound=" + bound
                + " startInFlight=" + startInFlight
                + " stopInFlight=" + stopInFlight + "]"
                + " -> " + fx;
        log.addLast(line);
        while (log.size() > LOG_CAPACITY) {
            log.removeFirst();
        }
    }
}
