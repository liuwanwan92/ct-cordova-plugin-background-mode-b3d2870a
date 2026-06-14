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
 * Plain, Android-free value object holding what was actually OBSERVED about the
 * foreground service and its notification sound. This is the input to
 * {@link DiagnosticsClassifier}.
 *
 * Three-state fields are modelled with boxed {@link Boolean}:
 *   {@code Boolean.TRUE}  = observed true,
 *   {@code Boolean.FALSE} = observed false,
 *   {@code null}          = could NOT be observed (OEM-filtered API, version floor, or a
 *                           thrown system call). null is NEVER treated as false.
 *
 * The collector ({@link ServiceDiagnostics}) fills the fields; the classifier only reads
 * them. Keeping this class free of Android types is what lets the verdict logic be unit
 * tested (and mirrored by tests/rules.json + the Node spec).
 */
public class DiagnosticsSnapshot {

    // --- which reading this is, for the log line ("T0" | "T1" | "teardown") ---
    public String phase = "T0";

    // ====================================================================
    // Fields consumed by the classifier (verdict)
    // ====================================================================

    /** Was the service configured silent (no notification by design)? */
    public Boolean wasSilentConfigured = Boolean.FALSE;

    /** Simple class name of an exception thrown by startForeground(), or null if none. */
    public String startForegroundError = null;

    /** Simple class name of an exception thrown by the plugin's startService(), or null. */
    public String backgroundStartError = null;

    /** Is the partial wake lock currently held? */
    public Boolean wakeLockHeld = null;

    /** Effectively foreground at T0 (getMyMemoryState == FGS importance, or running-service .foreground). */
    public Boolean t0ForegroundEffective = null;

    /** Effectively foreground at T1 (the delayed re-check — sustainability is judged here). */
    public Boolean t1ForegroundEffective = null;

    /** Was our ongoing notification actually posted at T1 (getActiveNotifications, M+)? */
    public Boolean t1NotificationActive = null;

    // ====================================================================
    // Fields consumed by the classifier (sound)
    // ====================================================================

    /** Running on a pre-Oreo (API < 26) device, where notification channels do not exist. */
    public Boolean sdkPreO = Boolean.FALSE;

    /** Running on Oreo+ (API >= 26) where notification channels apply. */
    public Boolean sdkO = Boolean.FALSE;

    /** Pre-O: does the built notification set a sound / DEFAULT_SOUND? */
    public Boolean legacyHasSound = null;

    /** App-level notifications enabled (areNotificationsEnabled, 24+). */
    public Boolean notificationsEnabled = null;

    /** Do-Not-Disturb is on in a non-ALL mode (getCurrentInterruptionFilter != ALL, 23+). */
    public Boolean dndActive = null;

    /** O+: does our channel exist? */
    public Boolean channelExists = null;

    /** O+: channel importance == NONE (user blocked the channel). */
    public Boolean channelImportanceNone = null;

    /** O+: channel will actually make sound (importance >= DEFAULT AND a sound is set). */
    public Boolean channelAudible = null;

    // ====================================================================
    // Raw values — logged for diagnosis, NOT read by the classifier
    // ====================================================================

    public int sdkInt = 0;
    public int channelImportance = -1;      // raw, -1 if unknown
    public int intendedImportance = -1;     // what the plugin requests (IMPORTANCE_LOW)
    public boolean channelImportanceMismatch = false;
    public boolean recreatedFromStickyRestart = false;
    public boolean rapidToggle = false;
    public int transitions = 0;
    public long msSinceLastTransition = -1;
    public int pid = 0;
    public long dT0Ms = -1;                  // elapsed between T0 and this reading

    private static String tri(Boolean b) {
        return b == null ? "unknown" : (b ? "true" : "false");
    }

    /**
     * One stable, greppable {@code key=value} line. The classifier's verdict/sound are
     * appended by the caller (which has the {@link DiagnosticsClassifier.Result}).
     */
    public String toLogString() {
        StringBuilder sb = new StringBuilder(256);
        sb.append("phase=").append(phase)
          .append(" silent=").append(tri(wasSilentConfigured))
          .append(" startFgError=").append(startForegroundError == null ? "none" : startForegroundError)
          .append(" bgStartError=").append(backgroundStartError == null ? "none" : backgroundStartError)
          .append(" wl=").append(tri(wakeLockHeld))
          .append(" fgPrev=").append(tri(t0ForegroundEffective))
          .append(" fgNow=").append(tri(t1ForegroundEffective))
          .append(" notif=").append(tri(t1NotificationActive))
          .append(" sticky=").append(recreatedFromStickyRestart)
          .append(" rapidToggle=").append(rapidToggle)
          .append(" transitions=").append(transitions)
          .append(" msSinceTransition=").append(msSinceLastTransition)
          .append(" dT0=").append(dT0Ms).append("ms")
          .append(" pid=").append(pid)
          .append(" sdk=").append(sdkInt)
          .append(" channelExists=").append(tri(channelExists))
          .append(" importance=").append(channelImportance)
          .append(" intended=").append(intendedImportance)
          .append(" mismatch=").append(channelImportanceMismatch)
          .append(" channelAudible=").append(tri(channelAudible))
          .append(" notifEnabled=").append(tri(notificationsEnabled))
          .append(" dnd=").append(tri(dndActive));
        return sb.toString();
    }
}
