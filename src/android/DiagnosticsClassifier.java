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
 * Pure, Android-free decision logic that turns an observed {@link DiagnosticsSnapshot}
 * into a {@link Result} (a foreground-service {@link Verdict} + a {@link SoundVerdict}).
 *
 * The rules are ordered, first-match-wins. They are the SAME rules expressed as data in
 * {@code tests/rules.json}; the Node spec ({@code tests/diagnostics.test.js}) drives that
 * data over fixtures AND asserts the canonical JSON embedded below is semantically
 * identical to {@code tests/rules.json}. So:
 *
 *   - tests/rules.json is the single source of truth for EXPECTED behaviour;
 *   - the embedded block is kept in lockstep with it by the parity test;
 *   - the if-chain in {@link #classifyVerdict}/{@link #classifySound} below is a 1:1
 *     transcription of that block — each branch is tagged with its rule id so a reviewer
 *     can verify the transcription by eye. Keep branches to plain matcher expressions.
 *
 * Limitation (stated honestly): the test guarantees rules.json == the embedded JSON; the
 * if-chain matching that JSON is by review. That is why every branch is annotated and uses
 * only the three matcher helpers below.
 *
 * This class is stateless and side-effect free, so it is safe to call from any thread
 * (the service classifies on both the main thread and the delayed re-check).
 */
/*
CANONICAL_RULES_JSON_BEGIN
{
  "verdictRules": [
    { "id": "r0a_start_foreground_threw",  "when": { "startForegroundError": "notNull" }, "verdict": "NOT_RUNNING",                "reason": "start_foreground_threw" },
    { "id": "r0b_background_start_threw",  "when": { "backgroundStartError": "notNull" }, "verdict": "NOT_RUNNING",                "reason": "background_start_threw" },
    { "id": "r1a_silent_sustainable",      "when": { "wasSilentConfigured": "eqTrue", "wakeLockHeld": "eqTrue", "t1ForegroundEffective": "eqTrue" }, "verdict": "SUSTAINABLE",        "reason": "silent_foreground_held" },
    { "id": "r1b_silent_wakelock_only",    "when": { "wasSilentConfigured": "eqTrue", "wakeLockHeld": "eqTrue" }, "verdict": "WAKELOCK_ONLY",  "reason": "silent_wakelock_only" },
    { "id": "r1c_silent_not_running",      "when": { "wasSilentConfigured": "eqTrue" }, "verdict": "NOT_RUNNING",                  "reason": "silent_nothing_held" },
    { "id": "r2_torn_down_in_window",      "when": { "t0ForegroundEffective": "eqTrue", "t1ForegroundEffective": "eqFalse" }, "verdict": "NOT_RUNNING",  "reason": "torn_down_within_window" },
    { "id": "r3_notification_residue",     "when": { "t1NotificationActive": "eqTrue", "t1ForegroundEffective": "eqFalse" }, "verdict": "NOTIFICATION_RESIDUE_ONLY", "reason": "notification_present_not_foreground" },
    { "id": "r4_sustainable",              "when": { "t1ForegroundEffective": "eqTrue", "wakeLockHeld": "eqTrue" }, "verdict": "SUSTAINABLE",  "reason": "foreground_and_wakelock_held" },
    { "id": "r5_wakelock_only",            "when": { "wakeLockHeld": "eqTrue", "t1ForegroundEffective": "eqFalse" }, "verdict": "WAKELOCK_ONLY", "reason": "wakelock_held_not_foreground" },
    { "id": "r6_not_running",              "when": { "wakeLockHeld": "eqFalse", "t1ForegroundEffective": "eqFalse" }, "verdict": "NOT_RUNNING",  "reason": "nothing_held" },
    { "id": "r7_indeterminate",           "when": {}, "verdict": "INDETERMINATE", "reason": "insufficient_signal" }
  ],
  "soundRules": [
    { "id": "s0_pre_o_intended_silent", "when": { "sdkPreO": "eqTrue", "legacyHasSound": "eqFalse" }, "verdict": "SILENT",        "reason": "pre_o_intended_silent" },
    { "id": "s1_pre_o_has_sound",       "when": { "sdkPreO": "eqTrue", "legacyHasSound": "eqTrue" },  "verdict": "WILL_RING",     "reason": "pre_o_sound_set" },
    { "id": "s2_notifications_disabled","when": { "notificationsEnabled": "eqFalse" },                "verdict": "SILENT",        "reason": "notifications_disabled" },
    { "id": "s3_dnd_active",            "when": { "dndActive": "eqTrue" },                            "verdict": "INDETERMINATE", "reason": "dnd_active" },
    { "id": "s4_channel_missing",       "when": { "sdkO": "eqTrue", "channelExists": "eqFalse" },     "verdict": "INDETERMINATE", "reason": "channel_missing" },
    { "id": "s5_channel_user_blocked",  "when": { "sdkO": "eqTrue", "channelImportanceNone": "eqTrue" }, "verdict": "SILENT",     "reason": "channel_user_blocked" },
    { "id": "s6_channel_low_or_silent", "when": { "sdkO": "eqTrue", "channelAudible": "eqFalse" },    "verdict": "SILENT",        "reason": "channel_low_or_no_sound" },
    { "id": "s7_channel_audible",       "when": { "sdkO": "eqTrue", "channelAudible": "eqTrue" },     "verdict": "WILL_RING",     "reason": "channel_audible" },
    { "id": "s8_indeterminate",         "when": {},                                                   "verdict": "INDETERMINATE", "reason": "sound_state_unknown" }
  ]
}
CANONICAL_RULES_JSON_END
*/
public final class DiagnosticsClassifier {

    private DiagnosticsClassifier() {}

    /** Foreground-service end-state. */
    public enum Verdict {
        SUSTAINABLE,
        NOTIFICATION_RESIDUE_ONLY,
        WAKELOCK_ONLY,
        NOT_RUNNING,
        INDETERMINATE
    }

    /** Whether the foreground notification will actually make a sound. */
    public enum SoundVerdict {
        WILL_RING,
        SILENT,
        INDETERMINATE
    }

    /** Combined classification result. */
    public static final class Result {
        public final Verdict verdict;
        public final String reason;
        public final SoundVerdict sound;
        public final String soundReason;

        Result(Verdict verdict, String reason, SoundVerdict sound, String soundReason) {
            this.verdict = verdict;
            this.reason = reason;
            this.sound = sound;
            this.soundReason = soundReason;
        }

        /** Appendable to the snapshot's log line. */
        public String toLogFragment() {
            return "verdict=" + verdict + " reason=" + reason
                 + " sound=" + sound + " soundReason=" + soundReason;
        }
    }

    public static Result classify(DiagnosticsSnapshot s) {
        VR v = classifyVerdict(s);
        SR snd = classifySound(s);
        return new Result(v.verdict, v.reason, snd.sound, snd.reason);
    }

    // --- matcher helpers (vocabulary MUST match tests/evaluator.js) ---
    private static boolean eqTrue(Boolean b)  { return Boolean.TRUE.equals(b); }
    private static boolean eqFalse(Boolean b) { return Boolean.FALSE.equals(b); }
    private static boolean notNull(Object o)  { return o != null; }

    // Immutable carriers so each rule is a single, side-effect-free return.
    private static final class VR {
        final Verdict verdict; final String reason;
        VR(Verdict v, String r) { verdict = v; reason = r; }
    }
    private static final class SR {
        final SoundVerdict sound; final String reason;
        SR(SoundVerdict v, String r) { sound = v; reason = r; }
    }

    /** Verdict rule chain — a 1:1 transcription of verdictRules in the embedded JSON. */
    private static VR classifyVerdict(DiagnosticsSnapshot s) {
        if (notNull(s.startForegroundError))                                                              // r0a
            return new VR(Verdict.NOT_RUNNING, "start_foreground_threw");
        if (notNull(s.backgroundStartError))                                                             // r0b
            return new VR(Verdict.NOT_RUNNING, "background_start_threw");
        if (eqTrue(s.wasSilentConfigured) && eqTrue(s.wakeLockHeld) && eqTrue(s.t1ForegroundEffective))  // r1a
            return new VR(Verdict.SUSTAINABLE, "silent_foreground_held");
        if (eqTrue(s.wasSilentConfigured) && eqTrue(s.wakeLockHeld))                                     // r1b
            return new VR(Verdict.WAKELOCK_ONLY, "silent_wakelock_only");
        if (eqTrue(s.wasSilentConfigured))                                                               // r1c
            return new VR(Verdict.NOT_RUNNING, "silent_nothing_held");
        if (eqTrue(s.t0ForegroundEffective) && eqFalse(s.t1ForegroundEffective))                         // r2
            return new VR(Verdict.NOT_RUNNING, "torn_down_within_window");
        if (eqTrue(s.t1NotificationActive) && eqFalse(s.t1ForegroundEffective))                          // r3
            return new VR(Verdict.NOTIFICATION_RESIDUE_ONLY, "notification_present_not_foreground");
        if (eqTrue(s.t1ForegroundEffective) && eqTrue(s.wakeLockHeld))                                   // r4
            return new VR(Verdict.SUSTAINABLE, "foreground_and_wakelock_held");
        if (eqTrue(s.wakeLockHeld) && eqFalse(s.t1ForegroundEffective))                                  // r5
            return new VR(Verdict.WAKELOCK_ONLY, "wakelock_held_not_foreground");
        if (eqFalse(s.wakeLockHeld) && eqFalse(s.t1ForegroundEffective))                                 // r6
            return new VR(Verdict.NOT_RUNNING, "nothing_held");
        return new VR(Verdict.INDETERMINATE, "insufficient_signal");                                     // r7
    }

    /** Sound rule chain — a 1:1 transcription of soundRules in the embedded JSON. */
    private static SR classifySound(DiagnosticsSnapshot s) {
        if (eqTrue(s.sdkPreO) && eqFalse(s.legacyHasSound))                                             // s0
            return new SR(SoundVerdict.SILENT, "pre_o_intended_silent");
        if (eqTrue(s.sdkPreO) && eqTrue(s.legacyHasSound))                                              // s1
            return new SR(SoundVerdict.WILL_RING, "pre_o_sound_set");
        if (eqFalse(s.notificationsEnabled))                                                             // s2
            return new SR(SoundVerdict.SILENT, "notifications_disabled");
        if (eqTrue(s.dndActive))                                                                         // s3
            return new SR(SoundVerdict.INDETERMINATE, "dnd_active");
        if (eqTrue(s.sdkO) && eqFalse(s.channelExists))                                                  // s4
            return new SR(SoundVerdict.INDETERMINATE, "channel_missing");
        if (eqTrue(s.sdkO) && eqTrue(s.channelImportanceNone))                                           // s5
            return new SR(SoundVerdict.SILENT, "channel_user_blocked");
        if (eqTrue(s.sdkO) && eqFalse(s.channelAudible))                                                 // s6
            return new SR(SoundVerdict.SILENT, "channel_low_or_no_sound");
        if (eqTrue(s.sdkO) && eqTrue(s.channelAudible))                                                  // s7
            return new SR(SoundVerdict.WILL_RING, "channel_audible");
        return new SR(SoundVerdict.INDETERMINATE, "sound_state_unknown");                                // s8
    }
}
