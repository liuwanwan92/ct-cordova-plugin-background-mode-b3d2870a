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
import org.junit.Test;

import de.appplant.cordova.plugin.background.BackgroundModeStateMachine.Result;

import static org.junit.Assert.*;

/**
 * Regression tests for {@link BackgroundModeStateMachine}.
 *
 * <p>Covers the three bug categories reported on Android:</p>
 * <ol>
 *   <li><b>Repeated calls</b> — enable/disable/pause/resume called
 *       multiple times in a row must be idempotent.</li>
 *   <li><b>Fast switching</b> — rapid enable→disable→enable cycles
 *       must not emit orphan ACTIVATE events or leave the state
 *       machine stuck.</li>
 *   <li><b>Recovery mid-transition</b> — an async
 *       {@code onServiceConnected} that arrives after the user has
 *       disabled or re-enabled the plugin must be silently discarded.</li>
 * </ol>
 */
public class BackgroundModeStateMachineTest {

    private BackgroundModeStateMachine sm;

    @Before
    public void setUp() {
        sm = new BackgroundModeStateMachine();
    }

    // ── helpers ─────────────────────────────────────────────────────

    private static void assertNoAction(Result r) {
        assertNotNull("result must not be null", r);
        assertFalse("unexpected doStartService",  r.doStartService);
        assertFalse("unexpected doStopService",   r.doStopService);
        assertFalse("unexpected fireActivate",     r.fireActivate);
        assertFalse("unexpected fireDeactivate",   r.fireDeactivate);
        assertFalse("unexpected fireFailure",      r.fireFailure);
    }

    private static void assertStartOnly(Result r) {
        assertNotNull(r);
        assertTrue ("expected doStartService",  r.doStartService);
        assertFalse("unexpected doStopService",  r.doStopService);
        assertFalse("unexpected fireActivate",   r.fireActivate);
        assertFalse("unexpected fireDeactivate", r.fireDeactivate);
        assertFalse("unexpected fireFailure",    r.fireFailure);
    }

    private static void assertStopOnly(Result r) {
        assertNotNull(r);
        assertFalse("unexpected doStartService",  r.doStartService);
        assertTrue ("expected doStopService",      r.doStopService);
        assertFalse("unexpected fireActivate",     r.fireActivate);
        assertTrue ("expected fireDeactivate",     r.fireDeactivate);
        assertFalse("unexpected fireFailure",      r.fireFailure);
    }

    private static void assertStopNoDeactivate(Result r) {
        assertNotNull(r);
        assertFalse("unexpected doStartService",  r.doStartService);
        assertTrue ("expected doStopService",      r.doStopService);
        assertFalse("unexpected fireActivate",     r.fireActivate);
        assertFalse("unexpected fireDeactivate",   r.fireDeactivate);
        assertFalse("unexpected fireFailure",      r.fireFailure);
    }

    private static void assertActivateOnly(Result r) {
        assertNotNull(r);
        assertFalse("unexpected doStartService",  r.doStartService);
        assertFalse("unexpected doStopService",   r.doStopService);
        assertTrue ("expected fireActivate",       r.fireActivate);
        assertFalse("unexpected fireDeactivate",   r.fireDeactivate);
        assertFalse("unexpected fireFailure",      r.fireFailure);
    }

    private static void assertDeactivateOnly(Result r) {
        assertNotNull(r);
        assertFalse("unexpected doStartService",  r.doStartService);
        assertFalse("unexpected doStopService",   r.doStopService);
        assertFalse("unexpected fireActivate",     r.fireActivate);
        assertTrue ("expected fireDeactivate",     r.fireDeactivate);
        assertFalse("unexpected fireFailure",      r.fireFailure);
    }

    private static void assertFailure(Result r) {
        assertNotNull(r);
        assertTrue("expected fireFailure", r.fireFailure);
        assertNotNull("failure message must not be null", r.failureMessage);
    }

    /** Simulate a successful bind: onServiceConnected with the current gen. */
    private Result simulateServiceConnected() {
        return sm.onServiceConnected(sm.getBindGeneration());
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 1. BASIC STATE TRANSITIONS
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void initialState() {
        assertTrue ("should start disabled",    sm.isDisabled());
        assertFalse("should not be in bg",      sm.isInBackground());
        assertFalse("should not be bound",      sm.isServiceBound());
        assertFalse("should not be active",     sm.isActive());
        assertEquals("generation should be 0",  0, sm.getBindGeneration());
    }

    @Test
    public void enableWhenForeground_doesNotStartService() {
        Result r = sm.enable();
        assertNoAction(r);
        assertFalse("should be enabled", sm.isDisabled());
    }

    @Test
    public void enableWhenBackground_startsService() {
        sm.pause();  // go to background (plugin disabled → no service)
        Result r = sm.enable();
        assertStartOnly(r);
        assertFalse(sm.isDisabled());
        assertTrue(sm.isInBackground());
    }

    @Test
    public void disable_stopsServiceWhenActive() {
        // enable + pause + service connected = active
        sm.enable();
        sm.pause();
        simulateServiceConnected();

        Result r = sm.disable();
        assertStopOnly(r);
        assertTrue ("should be disabled", sm.isDisabled());
        assertFalse("should not be bound", sm.isServiceBound());
        assertFalse("should not be active", sm.isActive());
    }

    @Test
    public void disable_noOpWhenAlreadyDisabled() {
        Result r = sm.disable();
        // No service is bound/active, so only the generation bumps.
        assertFalse(r.doStartService);
        assertFalse(r.doStopService);
        assertFalse(r.fireActivate);
        assertFalse(r.fireDeactivate);
        assertTrue("should be disabled", sm.isDisabled());
    }

    @Test
    public void pauseWhenEnabled_startsService() {
        sm.enable();
        Result r = sm.pause();
        assertStartOnly(r);
        assertTrue(sm.isInBackground());
    }

    @Test
    public void pauseWhenDisabled_noService() {
        Result r = sm.pause();
        assertNoAction(r);
        assertTrue(sm.isInBackground());
    }

    @Test
    public void resume_stopsServiceWhenActive() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();

        Result r = sm.resume();
        assertStopOnly(r);
        assertFalse(sm.isInBackground());
        assertFalse(sm.isServiceBound());
        assertFalse(sm.isActive());
    }

    @Test
    public void resume_noOpWhenNoService() {
        Result r = sm.resume();
        assertNoAction(r);
        assertFalse(sm.isInBackground());
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 2. REPEATED CALLS (IDEMPOTENCY)
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void repeatedEnable_isIdempotent() {
        sm.enable();
        Result r = sm.enable();
        assertNoAction(r);
    }

    @Test
    public void repeatedDisable_isIdempotent() {
        sm.disable();
        Result r = sm.disable();
        assertNoAction(r);
    }

    @Test
    public void repeatedPause_isIdempotent() {
        sm.pause();
        Result r = sm.pause();
        assertNoAction(r);
        assertTrue(sm.isInBackground());
    }

    @Test
    public void repeatedResume_isIdempotent() {
        sm.resume();
        Result r = sm.resume();
        assertNoAction(r);
        assertFalse(sm.isInBackground());
    }

    @Test
    public void repeatedServiceConnected_isIdempotent() {
        sm.enable();
        sm.pause();

        Result r1 = simulateServiceConnected();
        assertTrue(r1.fireActivate);

        Result r2 = simulateServiceConnected();
        assertFalse("second ACTIVATE must not fire", r2.fireActivate);
    }

    @Test
    public void repeatedDisableAfterStop_isIdempotent() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();
        sm.disable();

        Result r = sm.disable();
        assertFalse(r.doStopService);
        assertFalse(r.fireDeactivate);
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 3. FAST SWITCHING (RAPID TOGGLING)
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void fastEnableDisable_inForeground() {
        // enable then immediately disable before going to background
        Result r1 = sm.enable();
        assertNoAction(r1);

        Result r2 = sm.disable();
        // No service was started, so no stop/deactivate needed
        assertFalse(r2.doStopService);
        assertFalse(r2.fireDeactivate);
        assertTrue(sm.isDisabled());
    }

    @Test
    public void fastEnablePauseDisable_serviceConnectedAfterDisable() {
        // User enables, app goes to background, user disables — all
        // before the async onServiceConnected fires.
        Result r1 = sm.enable();
        assertNoAction(r1);  // foreground, no service

        Result r2 = sm.pause();
        assertStartOnly(r2); // starts service (ACTIVATE deferred)

        Result r3 = sm.disable();
        // Service not yet confirmed bound, so no unbind needed,
        // but generation is bumped to cancel pending bind.
        assertFalse("no stop (not yet bound)", r3.doStopService);
        assertFalse("no deactivate (never activated)", r3.fireDeactivate);

        // Now the delayed onServiceConnected arrives with the OLD gen
        int oldGen = sm.getBindGeneration() - 1;
        Result r4 = sm.onServiceConnected(oldGen);
        assertNoAction(r4);
        assertFalse("must not become active after disable", sm.isActive());
        assertFalse("must not become bound after disable",  sm.isServiceBound());
    }

    @Test
    public void fastEnablePauseDisable_serviceConnectedWithCurrentGen() {
        // Same as above, but onServiceConnected fires with the current
        // (post-disable) generation — still must not activate.
        sm.enable();
        sm.pause();
        int genAfterPause = sm.getBindGeneration();

        sm.disable();
        // Generation was bumped by disable
        assertTrue(sm.getBindGeneration() > genAfterPause);

        // Even if we pass the bumped gen, isDisabled blocks it
        Result r = sm.onServiceConnected(sm.getBindGeneration());
        assertFalse("disabled plugin must not activate", r.fireActivate);
    }

    @Test
    public void rapidEnableDisableEnable_inBackground() {
        // App is already in background.  User toggles enable→disable→enable.
        sm.pause();  // bg, plugin disabled

        // enable #1
        Result r1 = sm.enable();
        assertStartOnly(r1);
        int gen1 = sm.getBindGeneration();

        // disable
        Result r2 = sm.disable();
        assertFalse(r2.doStopService);  // not yet bound
        assertFalse(r2.fireDeactivate); // never activated
        int gen2 = sm.getBindGeneration();
        assertTrue("gen must advance on disable", gen2 > gen1);

        // enable #2
        Result r3 = sm.enable();
        assertStartOnly(r3);
        int gen3 = sm.getBindGeneration();
        assertTrue("gen must advance on re-enable", gen3 > gen2);

        // Old onServiceConnected from enable #1 arrives
        Result r4 = sm.onServiceConnected(gen1);
        assertFalse("stale gen1 must be ignored", r4.fireActivate);

        // Current onServiceConnected arrives
        Result r5 = sm.onServiceConnected(gen3);
        assertTrue("current gen3 must activate", r5.fireActivate);
        assertTrue(sm.isActive());
        assertTrue(sm.isServiceBound());
    }

    @Test
    public void rapidToggle10Cycles_onlyLatestGenWins() {
        sm.pause(); // go to background

        int lastGen = -1;

        for (int i = 0; i < 10; i++) {
            sm.enable();
            lastGen = sm.getBindGeneration();
            sm.disable();
        }

        // Final state: disabled, in background
        assertTrue(sm.isDisabled());
        assertTrue(sm.isInBackground());

        // Old gen must not activate
        Result r = sm.onServiceConnected(lastGen);
        assertFalse("plugin disabled — must not activate", r.fireActivate);
    }

    @Test
    public void rapidToggle_endsEnabled_lastGenActivates() {
        sm.pause();

        int lastGen = -1;

        for (int i = 0; i < 5; i++) {
            sm.enable();
            lastGen = sm.getBindGeneration();
            sm.disable();
        }

        // One final enable
        sm.enable();
        int finalGen = sm.getBindGeneration();

        // The loop's last gen must not activate
        Result r1 = sm.onServiceConnected(lastGen);
        assertFalse(r1.fireActivate);

        // The final gen must activate
        Result r2 = sm.onServiceConnected(finalGen);
        assertTrue(r2.fireActivate);
        assertTrue(sm.isActive());
    }

    @Test
    public void rapidMultiCycle_withResumeInBetween() {
        // Cycle 1: enable → pause → service connected → resume → disable
        sm.enable();
        Result r1 = sm.pause();
        assertStartOnly(r1);
        simulateServiceConnected();
        assertTrue(sm.isActive());

        Result r2 = sm.resume();
        assertStopOnly(r2);
        assertFalse(sm.isActive());

        sm.disable();

        // Cycle 2: enable → pause → service connected
        sm.enable();
        Result r3 = sm.pause();
        assertStartOnly(r3);

        Result r4 = simulateServiceConnected();
        assertTrue("must activate on second cycle", r4.fireActivate);
        assertTrue(sm.isActive());
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 4. RECOVERY MID-TRANSITION (STALE CALLBACKS)
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void staleServiceConnected_afterDisable() {
        sm.enable();
        sm.pause();
        int gen = sm.getBindGeneration();

        sm.disable();

        Result r = sm.onServiceConnected(gen);
        assertNoAction(r);
        assertFalse(sm.isActive());
        assertFalse(sm.isServiceBound());
    }

    @Test
    public void staleServiceConnected_afterResumeAndDisable() {
        sm.enable();
        sm.pause();
        int gen = sm.getBindGeneration();

        // Resume cancels the pending bind
        sm.resume();
        // Disable for good measure
        sm.disable();

        Result r = sm.onServiceConnected(gen);
        assertNoAction(r);
        assertFalse(sm.isActive());
    }

    @Test
    public void staleServiceConnected_afterReEnable_newGenWins() {
        sm.enable();
        sm.pause();
        int oldGen = sm.getBindGeneration();

        sm.disable();
        sm.enable();
        int newGen = sm.getBindGeneration();

        // Old gen must be rejected
        Result r1 = sm.onServiceConnected(oldGen);
        assertFalse("old gen rejected", r1.fireActivate);

        // New gen must be accepted
        Result r2 = sm.onServiceConnected(newGen);
        assertTrue("new gen accepted", r2.fireActivate);
        assertTrue(sm.isActive());
    }

    @Test
    public void staleServiceConnected_zeroGen_afterReset() {
        // Generation 0 is the initial value.  After any transition,
        // passing gen 0 must be rejected.
        sm.enable();
        sm.pause();

        Result r = sm.onServiceConnected(0);
        assertFalse("gen 0 must be stale after bind", r.fireActivate);
    }

    @Test
    public void serviceConnected_afterResetAll() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();
        int gen = sm.getBindGeneration();

        sm.resetAll();

        Result r = sm.onServiceConnected(gen);
        assertNoAction(r);
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 5. SERVICE DISCONNECTED
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void serviceDisconnected_firesFailure() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();

        Result r = sm.onServiceDisconnected();
        assertFailure(r);
        assertEquals("service disconnected", r.failureMessage);
        assertFalse("isBind should be cleared", sm.isServiceBound());
        // isActive is intentionally left as-is (service may reconnect)
    }

    @Test
    public void serviceDisconnected_noOpWhenNotBound() {
        Result r = sm.onServiceDisconnected();
        assertNoAction(r);
    }

    @Test
    public void serviceDisconnected_thenResume_stopsCleanly() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();
        sm.onServiceDisconnected();

        // Now resume: should fire DEACTIVATE (since isActive is still true)
        Result r = sm.resume();
        assertTrue("DEACTIVATE fires on resume after disconnect",
                r.fireDeactivate);
        assertFalse(r.doStopService); // isBind was already false
        assertFalse(sm.isActive());
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 6. BIND FAILURE
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void onBindFailure_resetsIsBind() {
        sm.enable();
        sm.pause();
        // Pretend bindService returned true, but we haven't called
        // onServiceConnected yet.  Simulate a failure.
        Result r = sm.onBindFailure("bindService returned false");
        assertFailure(r);
        assertEquals("bindService returned false", r.failureMessage);
        assertFalse(sm.isServiceBound());
    }

    @Test
    public void onBindFailure_allowsRetry_viaResumeAndPause() {
        // After a bind failure, isBind is cleared so the next
        // start attempt is not blocked.
        sm.enable();
        sm.pause();
        sm.onBindFailure("temporary failure");

        // Simulate the bridge cleaning up (resume) and then a fresh
        // attempt (pause again while still enabled).
        sm.resume();    // clears bg flag
        Result r = sm.pause(); // back to bg, enabled → should start
        assertStartOnly(r);
    }

    @Test
    public void bindFailure_thenDisable_thenEnable_restarts() {
        // Full cycle: enable → pause → bind fails → disable → re-enable
        sm.enable();
        sm.pause();
        int gen1 = sm.getBindGeneration();

        // bindService failed
        Result r1 = sm.onBindFailure("fail");
        assertFailure(r1);
        assertFalse(sm.isServiceBound());

        // Disable
        Result r2 = sm.disable();
        assertFalse(r2.doStopService);   // wasn't bound
        assertFalse(r2.fireDeactivate);  // never activated
        assertTrue(sm.isDisabled());

        // Re-enable (still in background)
        Result r3 = sm.enable();
        assertStartOnly(r3);
        int gen2 = sm.getBindGeneration();
        assertTrue("gen must advance", gen2 > gen1);

        // Service connects with new gen
        Result r4 = sm.onServiceConnected(gen2);
        assertTrue(r4.fireActivate);
        assertTrue(sm.isActive());
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 7. RESET
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void resetAll_clearsEverything() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();

        Result r = sm.resetAll();
        assertTrue("should stop service", r.doStopService);
        assertFalse(r.fireActivate);
        assertFalse(r.fireDeactivate);

        assertTrue ("should be disabled", sm.isDisabled());
        assertFalse("should not be in bg", sm.isInBackground());
        assertFalse("should not be bound", sm.isServiceBound());
        assertFalse("should not be active", sm.isActive());
    }

    @Test
    public void resetAll_fromInitialState() {
        Result r = sm.resetAll();
        // Nothing to stop
        assertFalse(r.doStopService);
        assertFalse(r.fireActivate);
        assertFalse(r.fireDeactivate);
    }

    @Test
    public void resetAll_invalidatesStaleCallbacks() {
        sm.enable();
        sm.pause();
        int genBefore = sm.getBindGeneration();

        sm.resetAll();

        Result r = sm.onServiceConnected(genBefore);
        assertFalse("stale gen after reset", r.fireActivate);
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 8. STATE INVARIANTS (properties that must ALWAYS hold)
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void invariant_bindGenerationAlwaysIncreases() {
        int prev = sm.getBindGeneration();

        sm.enable();
        sm.pause();
        assertTrue(sm.getBindGeneration() > prev);
        prev = sm.getBindGeneration();

        sm.disable();
        assertTrue(sm.getBindGeneration() > prev);
        prev = sm.getBindGeneration();

        sm.enable();
        assertTrue(sm.getBindGeneration() > prev);
    }

    @Test
    public void invariant_activateRequiresEnabled() {
        // Plugin starts disabled.  Go to background.
        sm.pause();
        assertTrue(sm.isInBackground());
        assertTrue(sm.isDisabled());

        // No service should have started (disabled)
        assertEquals("generation should not advance when disabled",
                0, sm.getBindGeneration());

        // Even if onServiceConnected fires (shouldn't happen in practice),
        // the disabled flag blocks ACTIVATE.
        Result r = sm.onServiceConnected(sm.getBindGeneration());
        assertFalse("disabled plugin must not activate", r.fireActivate);
        assertFalse(sm.isActive());
    }

    @Test
    public void invariant_noActivateWithoutDeactivate() {
        // After ACTIVATE, another ACTIVATE must not fire until
        // DEACTIVATE has fired.
        sm.enable();
        sm.pause();
        Result r1 = simulateServiceConnected();
        assertTrue(r1.fireActivate);

        // Try to activate again (same gen)
        Result r2 = simulateServiceConnected();
        assertFalse("duplicate ACTIVATE blocked", r2.fireActivate);

        // Deactivate
        Result r3 = sm.resume();
        assertTrue(r3.fireDeactivate);

        // Now a fresh cycle should work
        sm.pause();
        Result r4 = simulateServiceConnected();
        assertTrue("new ACTIVATE after DEACTIVATE", r4.fireActivate);
    }

    @Test
    public void invariant_noDeactivateWithoutActivate() {
        // DEACTIVATE must never fire if ACTIVATE was never fired.
        sm.enable();
        // No pause, no service started
        Result r = sm.disable();
        assertFalse("no DEACTIVATE without prior ACTIVATE", r.fireDeactivate);
    }

    @Test
    public void invariant_isBoundOnlyAfterConnected() {
        sm.enable();
        sm.pause();
        // Service bind initiated but onServiceConnected not yet called
        assertFalse("isBind must be false until connected",
                sm.isServiceBound());

        simulateServiceConnected();
        assertTrue("isBind true after connected", sm.isServiceBound());
    }

    @Test
    public void invariant_isActiveTracksActivateDeactivate() {
        assertFalse(sm.isActive());

        sm.enable();
        sm.pause();
        assertFalse(sm.isActive()); // ACTIVATE not yet fired

        simulateServiceConnected();
        assertTrue(sm.isActive()); // ACTIVATE fired

        sm.resume();
        assertFalse(sm.isActive()); // DEACTIVATE fired
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 9. INTERLEAVED LIFECYCLE + ENABLE/DISABLE SEQUENCES
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void pauseBeforeEnable_noServiceUntilEnable() {
        Result r1 = sm.pause();
        assertNoAction(r1); // disabled

        Result r2 = sm.enable();
        assertStartOnly(r2); // now enabled + in bg → start
    }

    @Test
    public void enableBeforePause_noServiceUntilPause() {
        Result r1 = sm.enable();
        assertNoAction(r1); // in foreground

        Result r2 = sm.pause();
        assertStartOnly(r2); // now enabled + in bg → start
    }

    @Test
    public void disableWhileActive_resumeStillWorks() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();

        sm.disable();
        assertTrue(sm.isDisabled());

        // Resume should still clean up
        Result r = sm.resume();
        // Service was already stopped by disable, so resume is a no-op
        assertNoAction(r);
    }

    @Test
    public void enablePauseDisableEnablePause_connected() {
        // Complex sequence that mimics a real user session
        sm.enable();
        sm.pause();
        int gen1 = sm.getBindGeneration();

        sm.disable(); // cancels pending bind
        int gen2 = sm.getBindGeneration();

        sm.enable();
        // We're still in background from the first pause
        int gen3 = sm.getBindGeneration();

        // gen1 and gen2 callbacks must be rejected
        assertFalse(sm.onServiceConnected(gen1).fireActivate);
        assertFalse(sm.onServiceConnected(gen2).fireActivate);

        // gen3 callback must be accepted
        Result r = sm.onServiceConnected(gen3);
        assertTrue(r.fireActivate);
        assertTrue(sm.isActive());

        // Now pause again (already in bg) — idempotent
        Result r2 = sm.pause();
        assertNoAction(r2);

        // Resume should stop cleanly
        Result r3 = sm.resume();
        assertTrue(r3.fireDeactivate);
        assertTrue(r3.doStopService);
    }

    @Test
    public void pauseResume_pauseResume_whileEnabled() {
        sm.enable();

        // Cycle 1
        sm.pause();
        simulateServiceConnected();
        assertTrue(sm.isActive());

        sm.resume();
        assertFalse(sm.isActive());

        // Cycle 2
        sm.pause();
        Result r = simulateServiceConnected();
        assertTrue("must activate on second cycle", r.fireActivate);
        assertTrue(sm.isActive());

        sm.resume();
        assertFalse(sm.isActive());
    }

    @Test
    public void pauseResumePauseResume_noEnable_neverActive() {
        // App goes to bg/fg repeatedly but plugin is never enabled
        for (int i = 0; i < 5; i++) {
            Result r1 = sm.pause();
            assertNoAction(r1);

            Result r2 = sm.resume();
            assertNoAction(r2);
        }

        assertFalse(sm.isActive());
        assertFalse(sm.isServiceBound());
    }

    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
    // 10. EDGE CASES
    // ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

    @Test
    public void disableWhenPaused_stopsAndDisables() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();
        assertTrue(sm.isActive());

        Result r = sm.disable();
        assertTrue(r.doStopService);
        assertTrue(r.fireDeactivate);
        assertTrue(sm.isDisabled());
        assertFalse(sm.isActive());

        // Resume should be a no-op now
        Result r2 = sm.resume();
        assertNoAction(r2);
    }

    @Test
    public void enableWhileActive_isNoOp() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();
        assertTrue(sm.isActive());

        // Enable again while already active
        Result r = sm.enable();
        assertNoAction(r);
        assertTrue(sm.isActive());
    }

    @Test
    public void generationNeverResets_toZero() {
        // After many cycles, generation should be well above 0
        for (int i = 0; i < 20; i++) {
            sm.enable();
            sm.pause();
            sm.disable();
            sm.resume();
        }
        assertTrue("generation must be positive after cycles",
                sm.getBindGeneration() > 0);

        // Gen 0 callback must always be stale
        Result r = sm.onServiceConnected(0);
        assertFalse(r.fireActivate);
    }

    @Test
    public void onBindFailure_messageIsPreserved() {
        sm.enable();
        sm.pause();

        String msg = "SecurityException: permission denied";
        Result r = sm.onBindFailure(msg);
        assertEquals(msg, r.failureMessage);
    }

    @Test
    public void onServiceDisconnected_messageIsFixed() {
        sm.enable();
        sm.pause();
        simulateServiceConnected();

        Result r = sm.onServiceDisconnected();
        assertEquals("service disconnected", r.failureMessage);
    }

    @Test
    public void fullLifecycle_enablePauseResumeDisable() {
        // 1. Enable
        Result r1 = sm.enable();
        assertNoAction(r1);
        assertFalse(sm.isDisabled());

        // 2. Pause (go to bg)
        Result r2 = sm.pause();
        assertStartOnly(r2);
        assertTrue(sm.isInBackground());

        // 3. Service connects
        Result r3 = simulateServiceConnected();
        assertActivateOnly(r3);
        assertTrue(sm.isActive());
        assertTrue(sm.isServiceBound());

        // 4. Resume (return to fg)
        Result r4 = sm.resume();
        assertTrue(r4.doStopService);
        assertTrue(r4.fireDeactivate);
        assertFalse(sm.isActive());
        assertFalse(sm.isServiceBound());
        assertFalse(sm.isInBackground());

        // 5. Disable
        Result r5 = sm.disable();
        assertFalse(r5.doStopService);  // already stopped
        assertFalse(r5.fireDeactivate); // already deactivated
        assertTrue(sm.isDisabled());
    }

    @Test
    public void fullLifecycle_pauseEnableResumeDisable() {
        // Alternative order: bg first, then enable

        // 1. Pause (go to bg while disabled)
        Result r1 = sm.pause();
        assertNoAction(r1);

        // 2. Enable (while in bg)
        Result r2 = sm.enable();
        assertStartOnly(r2);

        // 3. Service connects
        Result r3 = simulateServiceConnected();
        assertActivateOnly(r3);

        // 4. Resume
        Result r4 = sm.resume();
        assertTrue(r4.fireDeactivate);
        assertTrue(r4.doStopService);

        // 5. Disable
        Result r5 = sm.disable();
        assertFalse(r5.fireDeactivate);
    }
}
