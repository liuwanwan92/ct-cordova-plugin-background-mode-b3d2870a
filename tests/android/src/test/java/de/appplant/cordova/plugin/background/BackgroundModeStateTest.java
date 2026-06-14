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

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestWatcher;
import org.junit.runner.Description;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import de.appplant.cordova.plugin.background.BackgroundModeState.Effect;

import static de.appplant.cordova.plugin.background.BackgroundModeState.Effect.FIRE_ACTIVATE;
import static de.appplant.cordova.plugin.background.BackgroundModeState.Effect.FIRE_DEACTIVATE;
import static de.appplant.cordova.plugin.background.BackgroundModeState.Effect.FIRE_FAILURE;
import static de.appplant.cordova.plugin.background.BackgroundModeState.Effect.START;
import static de.appplant.cordova.plugin.background.BackgroundModeState.Effect.STOP;
import static de.appplant.cordova.plugin.background.BackgroundModeState.Effect.STOP_SILENT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for {@link BackgroundModeState}, the decision core behind
 * the BackgroundMode native bridge. Covers the failure modes seen in the field:
 * rapid enable/disable, switching foreground/background too fast, and a bind
 * whose result lands after the user already changed their mind ("recovery stuck
 * in the middle"). Every test is deterministic — there is no real threading,
 * the operation results are injected explicitly.
 */
public class BackgroundModeStateTest {

    private BackgroundModeState sm;

    /** Events that surfaced to JS during the current test, in order. */
    private final List<String> events = new ArrayList<String>();

    /** On failure, print the transition log so it is obvious where it stuck. */
    @Rule
    public final TestWatcher diagnostics = new TestWatcher() {
        @Override
        protected void failed(Throwable e, Description description) {
            System.out.println("=== " + description.getMethodName() + " FAILED ===");
            System.out.println("events=" + events);
            System.out.println(sm != null ? sm.dumpDiagnostics() : "(no state machine)");
        }
    };

    @Before
    public void setUp() {
        sm = new BackgroundModeState();
        events.clear();
    }

    // ───────────────────────── happy path (regression) ─────────────────────

    @Test
    public void happyPath_enableBackgroundForegroundDisable() {
        apply("enable");   // foreground: nothing happens yet
        apply("bg");       // becomes active
        apply("fg");       // deactivates
        apply("disable");

        assertEquals(Arrays.asList("activate", "deactivate"), events);
        assertConsistentWhenSettled();
    }

    @Test
    public void enableWhileForeground_doesNotActivateUntilBackground() {
        apply("enable");
        assertTrue(events.isEmpty());
        assertFalse(sm.isBound());

        apply("bg");
        assertEquals(Arrays.asList("activate"), events);
        assertTrue(sm.isBound());
    }

    // ───────────────────────────── idempotency ─────────────────────────────

    @Test
    public void repeatedEnableDisable_noDuplicateEvents() {
        apply("enable");
        apply("enable");          // no-op
        apply("bg");              // activate
        apply("enable");          // already active -> no-op, no duplicate activate
        assertEquals(Arrays.asList("activate"), events);

        events.clear();
        apply("disable");         // deactivate
        apply("disable");         // already off -> no-op, no duplicate deactivate
        assertEquals(Arrays.asList("deactivate"), events);
        assertConsistentWhenSettled();
    }

    @Test
    public void repeatedBackgroundForeground_noDuplicateEvents() {
        apply("enable");

        apply("bg");
        apply("bg");              // still background -> no duplicate activate
        assertEquals(Arrays.asList("activate"), events);

        events.clear();
        apply("fg");
        apply("fg");              // still foreground -> no duplicate deactivate
        assertEquals(Arrays.asList("deactivate"), events);
        assertConsistentWhenSettled();
    }

    // ─────────────────────────── switching too fast ────────────────────────

    @Test
    public void rapidBackgroundForegroundSwitch_eventsStrictlyAlternate() {
        apply("enable");
        apply("bg");
        apply("fg");
        apply("bg");
        apply("fg");

        assertEquals(Arrays.asList("activate", "deactivate", "activate", "deactivate"), events);
        assertFalse(sm.isBound());
        assertFalse(sm.wasLastReportedActive());
        assertConsistentWhenSettled();
    }

    // ─────────────────── recovery stuck in the middle ──────────────────────

    @Test
    public void staleBindResult_afterDisable_neverReportsActive() {
        sm.setEnabled(true);
        assertEquals(Arrays.asList(START), sm.enterBackground());

        // User disables before the bind result comes back. Nothing to stop yet.
        assertTrue(sm.setEnabled(false).isEmpty());

        // The (now stale) bind succeeds — it must be undone silently, with no
        // "activated" callback, because the user already turned it off.
        assertEquals(Arrays.asList(STOP_SILENT), sm.onStartResult(true, null));
        assertTrue(sm.onStopResult(true, null, false).isEmpty());

        assertFalse(sm.isBound());
        assertFalse(sm.wasLastReportedActive());
        assertTrue(sm.isQuiescent());
        assertConsistentWhenSettled();
    }

    @Test
    public void staleBindResult_afterForeground_neverReportsActive() {
        sm.setEnabled(true);
        assertEquals(Arrays.asList(START), sm.enterBackground());

        // App returns to the foreground while the bind is still in flight.
        assertTrue(sm.enterForeground().isEmpty());

        assertEquals(Arrays.asList(STOP_SILENT), sm.onStartResult(true, null));
        sm.onStopResult(true, null, false);

        assertFalse(sm.isBound());
        assertFalse(sm.wasLastReportedActive());
        assertConsistentWhenSettled();
    }

    // ─────────────────────────── failure recovery ──────────────────────────

    @Test
    public void bindFailure_doesNotWedge_andRecovers() {
        sm.setEnabled(true);
        assertEquals(Arrays.asList(START), sm.enterBackground());

        // bindService throws — the old code left isBind=true here and wedged.
        assertEquals(Arrays.asList(FIRE_FAILURE), sm.onStartResult(false, "boom"));
        assertFalse(sm.isBound());
        assertEquals("boom", sm.getLastError());
        assertTrue("must not be stuck with a pending start", sm.isQuiescent());

        // A later foreground/background cycle retries instead of staying dead.
        assertTrue(sm.enterForeground().isEmpty());
        assertEquals(Arrays.asList(START), sm.enterBackground());
        assertEquals(Arrays.asList(FIRE_ACTIVATE), sm.onStartResult(true, null));
        assertTrue(sm.isBound());
    }

    @Test
    public void unbindFailure_doesNotWedge_andRecovers() {
        sm.setEnabled(true);
        sm.enterBackground();
        sm.onStartResult(true, null);
        assertTrue(sm.isBound());

        assertEquals(Arrays.asList(STOP), sm.enterForeground());
        // unbindService throws "Service not registered" — must still settle to
        // bound=false so the next background can rebind.
        assertEquals(Arrays.asList(FIRE_FAILURE),
                sm.onStopResult(false, "Service not registered", true));
        assertFalse(sm.isBound());
        assertEquals("Service not registered", sm.getLastError());

        assertEquals(Arrays.asList(START), sm.enterBackground());
        assertEquals(Arrays.asList(FIRE_ACTIVATE), sm.onStartResult(true, null));
        assertTrue(sm.isBound());
    }

    @Test
    public void serviceLost_reportsFailure_andRebindsIfStillBackground() {
        sm.setEnabled(true);
        sm.enterBackground();
        sm.onStartResult(true, null);
        assertTrue(sm.isBound());

        // The bound service dies unexpectedly while still in the background.
        assertEquals(Arrays.asList(FIRE_FAILURE, START), sm.onServiceLost());
        assertEquals("service disconnected", sm.getLastError());

        assertEquals(Arrays.asList(FIRE_ACTIVATE), sm.onStartResult(true, null));
        assertTrue(sm.isBound());
    }

    // ───────────────────────────── diagnostics ─────────────────────────────

    @Test
    public void diagnostics_transitionLogShowsFailingStep() {
        sm.setEnabled(true);
        sm.enterBackground();
        sm.onStartResult(false, "boom");

        List<String> log = sm.getTransitionLog();
        assertTrue("log should record the failing step",
                containsSubstring(log, "onStartResult(ok=false, err=boom)"));
        assertTrue("failing step should show the FAILURE effect",
                containsSubstring(log, "FIRE_FAILURE"));
        assertTrue(sm.dumpDiagnostics().contains("lastError=boom"));

        // The failure event sent to JS carries the error so the cause is visible.
        String js = BackgroundModeState.buildEventJs(
                "failure", false, BackgroundModeState.jsString(sm.getLastError()));
        assertTrue(js.contains("boom"));
    }

    // ─────────────────────── JS string consistency ─────────────────────────

    @Test
    public void buildEventJs_matchesLegacyOutput() {
        assertEquals(
                "cordova.plugins.backgroundMode._setActive(true);"
                        + "cordova.plugins.backgroundMode.on('activate', null);"
                        + "cordova.plugins.backgroundMode.fireEvent('activate',null);",
                BackgroundModeState.buildEventJs("activate", true, null));

        assertEquals(
                "cordova.plugins.backgroundMode._setActive(false);"
                        + "cordova.plugins.backgroundMode.on('deactivate', null);"
                        + "cordova.plugins.backgroundMode.fireEvent('deactivate',null);",
                BackgroundModeState.buildEventJs("deactivate", false, null));

        assertEquals(
                "cordova.plugins.backgroundMode._setActive(false);"
                        + "cordova.plugins.backgroundMode.on('failure', 'boom');"
                        + "cordova.plugins.backgroundMode.fireEvent('failure','boom');",
                BackgroundModeState.buildEventJs("failure", false, BackgroundModeState.jsString("boom")));
    }

    @Test
    public void jsString_escapesSafely() {
        assertEquals("'boom'", BackgroundModeState.jsString("boom"));
        assertEquals("'null'", BackgroundModeState.jsString(null));
        assertEquals("'it\\'s \\\\ bad'", BackgroundModeState.jsString("it's \\ bad"));
    }

    // ───────────────────── invariant over many sequences ───────────────────

    @Test
    public void invariant_holdsAcrossScriptedSequences() {
        String[][] sequences = {
                {"enable", "bg", "fg", "disable"},
                {"bg", "enable", "fg"},
                {"enable", "bg", "bg", "fg", "fg"},
                {"enable", "disable", "bg", "fg"},
                {"enable", "bg", "disable", "fg", "enable", "bg"},
                {"bg", "fg", "bg", "fg", "enable", "bg"},
                {"enable", "bg", "fg", "bg", "disable", "fg", "enable", "bg"},
        };

        for (String[] seq : sequences) {
            setUp();
            for (String op : seq) {
                apply(op);
            }
            // After a fully-applied sequence the machine is quiescent, so the
            // service state and the active flag reported to JS must agree with
            // what the user asked for.
            assertTrue("not settled after " + Arrays.toString(seq), sm.isQuiescent());
            assertEquals("bound mismatch after " + Arrays.toString(seq),
                    sm.isEnabled() && sm.isInBackground(), sm.isBound());
            assertEquals("reported-active mismatch after " + Arrays.toString(seq),
                    sm.isBound(), sm.wasLastReportedActive());
        }
    }

    // ───────────────────────────── test helpers ────────────────────────────

    /** Dispatch one high-level op and execute its effects assuming bind/unbind succeed. */
    private void apply(String op) {
        switch (op) {
            case "enable":  run(sm.setEnabled(true));    break;
            case "disable": run(sm.setEnabled(false));   break;
            case "bg":      run(sm.enterBackground());   break;
            case "fg":      run(sm.enterForeground());   break;
            default: throw new IllegalArgumentException("unknown op: " + op);
        }
    }

    /**
     * Mimics the Android adapter for the common case where every bind/unbind
     * completes successfully and synchronously, recording the events that would
     * have been sent to JS.
     */
    private void run(List<Effect> effects) {
        for (Effect e : effects) {
            switch (e) {
                case START:          run(sm.onStartResult(true, null));        break;
                case STOP:           run(sm.onStopResult(true, null, true));   break;
                case STOP_SILENT:    run(sm.onStopResult(true, null, false));  break;
                case FIRE_ACTIVATE:  events.add("activate");                   break;
                case FIRE_DEACTIVATE:events.add("deactivate");                 break;
                case FIRE_FAILURE:   events.add("failure");                    break;
            }
        }
    }

    private void assertConsistentWhenSettled() {
        assertTrue(sm.isQuiescent());
        assertEquals(sm.isEnabled() && sm.isInBackground(), sm.isBound());
        assertEquals(sm.isBound(), sm.wasLastReportedActive());
    }

    private static boolean containsSubstring(List<String> lines, String needle) {
        for (String line : lines) {
            if (line.contains(needle)) return true;
        }
        return false;
    }
}
