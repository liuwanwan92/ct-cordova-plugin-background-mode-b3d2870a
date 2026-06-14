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

import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.service.notification.StatusBarNotification;

import java.util.List;

import static android.content.Context.ACTIVITY_SERVICE;
import static android.content.Context.NOTIFICATION_SERVICE;

/**
 * Collects what was ACTUALLY observed about the foreground service and its notification
 * sound into a {@link DiagnosticsSnapshot}. This is the only Android-bound piece of the
 * diagnostics; the classification ({@link DiagnosticsClassifier}) and its tests are
 * framework-free.
 *
 * Design rules (so a diagnostic read can never make things worse):
 *   - every system call is SDK-guarded and wrapped in its own try/catch;
 *   - on any failure or version floor the field is left {@code null} = "unknown"; we never
 *     fabricate a {@code false} (which would itself be a false positive of "dead");
 *   - the whole capture is side-effect free and may not throw into the service.
 *
 * The caller decorates the returned snapshot with lifecycle facts it owns
 * (recreatedFromStickyRestart, rapidToggle, transition counters, dT0Ms, and the carried-
 * over T0 foreground reading) before classifying.
 */
public final class ServiceDiagnostics {

    private ServiceDiagnostics() {}

    /**
     * Capture a "current moment" snapshot of OS-observable state.
     *
     * @param ctx                  any context (the service)
     * @param wakeLock             the partial wake lock, or null
     * @param wasSilent            whether the service was configured silent
     * @param channelId            the notification channel id used by the service
     * @param intendedImportance   the importance the plugin requests (IMPORTANCE_LOW)
     * @param startForegroundError simple class name of a startForeground() exception, or null
     * @param phase                "T0" | "T1" | "teardown" (log label only)
     */
    public static DiagnosticsSnapshot capture(Context ctx,
                                              PowerManager.WakeLock wakeLock,
                                              boolean wasSilent,
                                              String channelId,
                                              int intendedImportance,
                                              String startForegroundError,
                                              String phase) {
        DiagnosticsSnapshot s = new DiagnosticsSnapshot();
        try {
            int sdk = Build.VERSION.SDK_INT;
            s.phase = phase;
            s.sdkInt = sdk;
            s.sdkO = sdk >= 26;
            s.sdkPreO = sdk < 26;
            s.wasSilentConfigured = wasSilent;
            s.startForegroundError = startForegroundError;
            s.intendedImportance = intendedImportance;

            try { s.pid = Process.myPid(); } catch (Throwable ignored) {}

            // From the plugin side: an error stashed when startService() itself threw
            // (in which case ForegroundService.onCreate never ran).
            try { s.backgroundStartError = BackgroundMode.getLastStartServiceError(); } catch (Throwable ignored) {}

            // --- wake lock ---
            if (wakeLock == null) {
                s.wakeLockHeld = Boolean.FALSE;
            } else {
                try { s.wakeLockHeld = wakeLock.isHeld() ? Boolean.TRUE : Boolean.FALSE; }
                catch (Throwable t) { s.wakeLockHeld = null; }
            }

            ActivityManager am = null;
            try { am = (ActivityManager) ctx.getSystemService(ACTIVITY_SERVICE); } catch (Throwable ignored) {}

            // --- effectively foreground? (current reading -> classifier's "now" slot) ---
            s.t1ForegroundEffective = readForegroundEffective(am, sdk);

            NotificationManager nm = null;
            try { nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE); } catch (Throwable ignored) {}

            // --- did our ongoing notification actually post? ---
            s.t1NotificationActive = readNotificationActive(nm, sdk);

            // --- sound ---
            readSound(s, nm, sdk, channelId, intendedImportance);
        } catch (Throwable fatal) {
            // Never propagate; a partially-filled snapshot is still useful.
        }
        return s;
    }

    /**
     * TRUE  = positive evidence the process is at foreground-service level or higher;
     * FALSE = positive evidence it is not;
     * null  = could not determine (e.g. OEM-filtered running-services list pre-26).
     */
    private static Boolean readForegroundEffective(ActivityManager am, int sdk) {
        Boolean fromMemState = null;
        try {
            ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
            ActivityManager.getMyMemoryState(info); // API 16+, fills `info` for our own process
            if (sdk >= 26) {
                // Lower importance value == more important. FOREGROUND_SERVICE (125) or better
                // (e.g. FOREGROUND 100) means the process is foreground-protected.
                fromMemState = (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)
                        ? Boolean.TRUE : Boolean.FALSE;
            }
            // pre-26: importance cannot identify a foreground SERVICE specifically -> leave null
        } catch (Throwable t) {
            fromMemState = null;
        }
        if (Boolean.TRUE.equals(fromMemState)) return Boolean.TRUE;

        Boolean fromRunning = null;
        try {
            if (am != null) {
                List<ActivityManager.RunningServiceInfo> svcs = am.getRunningServices(Integer.MAX_VALUE);
                if (svcs != null && !svcs.isEmpty()) {
                    String target = ForegroundService.class.getName();
                    Boolean ours = null;
                    for (ActivityManager.RunningServiceInfo si : svcs) {
                        if (si != null && si.service != null && target.equals(si.service.getClassName())) {
                            ours = si.foreground ? Boolean.TRUE : Boolean.FALSE;
                            break;
                        }
                    }
                    // List was readable: present-and-foreground => TRUE; present-not-fg or absent => FALSE.
                    fromRunning = (ours != null) ? ours : Boolean.FALSE;
                } else {
                    fromRunning = null; // empty/unreadable (commonly OEM-filtered) => unknown
                }
            }
        } catch (Throwable t) {
            fromRunning = null;
        }
        if (Boolean.TRUE.equals(fromRunning)) return Boolean.TRUE;

        // No positive signal; return FALSE only if we have a concrete negative, else unknown.
        if (Boolean.FALSE.equals(fromMemState)) return Boolean.FALSE;
        if (Boolean.FALSE.equals(fromRunning)) return Boolean.FALSE;
        return null;
    }

    /** TRUE/FALSE if our notification id is/ isn't currently posted; null below M or on failure. */
    private static Boolean readNotificationActive(NotificationManager nm, int sdk) {
        if (nm == null || sdk < 23) return null; // getActiveNotifications is API 23+
        try {
            StatusBarNotification[] active = nm.getActiveNotifications();
            if (active == null) return null;
            for (StatusBarNotification sbn : active) {
                if (sbn != null && sbn.getId() == ForegroundService.NOTIFICATION_ID) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void readSound(DiagnosticsSnapshot s, NotificationManager nm, int sdk,
                                  String channelId, int intendedImportance) {
        // App-level notifications enabled (API 24+)
        if (nm != null && sdk >= 24) {
            try { s.notificationsEnabled = nm.areNotificationsEnabled() ? Boolean.TRUE : Boolean.FALSE; }
            catch (Throwable t) { s.notificationsEnabled = null; }
        }

        // Do-Not-Disturb (API 23+): non-ALL filter makes sound unreliable
        if (nm != null && sdk >= 23) {
            try {
                int filter = nm.getCurrentInterruptionFilter();
                if (filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                    s.dndActive = null;
                } else {
                    s.dndActive = (filter != NotificationManager.INTERRUPTION_FILTER_ALL)
                            ? Boolean.TRUE : Boolean.FALSE;
                }
            } catch (Throwable t) {
                s.dndActive = null;
            }
        }

        if (sdk >= 26) {
            // The effective channel state (immutable after first creation), read back.
            try {
                NotificationChannel ch = (nm != null) ? nm.getNotificationChannel(channelId) : null;
                if (nm == null) {
                    s.channelExists = null;
                } else if (ch == null) {
                    s.channelExists = Boolean.FALSE;
                } else {
                    s.channelExists = Boolean.TRUE;
                    int imp = ch.getImportance();
                    s.channelImportance = imp;
                    s.channelImportanceNone = (imp == NotificationManager.IMPORTANCE_NONE)
                            ? Boolean.TRUE : Boolean.FALSE;
                    boolean hasSound;
                    try { hasSound = ch.getSound() != null; } catch (Throwable t) { hasSound = false; }
                    s.channelAudible = (imp >= NotificationManager.IMPORTANCE_DEFAULT && hasSound)
                            ? Boolean.TRUE : Boolean.FALSE;
                    s.channelImportanceMismatch = (imp != intendedImportance);
                }
            } catch (Throwable t) {
                s.channelExists = null; // unreadable -> unknown -> s8 INDETERMINATE
            }
            s.legacyHasSound = null; // n/a on O+
        } else {
            // Pre-O: the plugin's makeNotification() sets neither setSound nor DEFAULT_SOUND
            // (and PRIORITY_MIN when hidden) -> silent by intent.
            s.legacyHasSound = Boolean.FALSE;
            s.channelExists = null;
        }
    }
}
