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

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.net.Uri;
import android.os.Build;

/**
 * Captures diagnostic information about notification channel and sound
 * configuration. This does NOT play sounds — it only records what the
 * notification is configured with, so the host app's sound module can
 * correlate "sometimes silent, sometimes plays" issues with the
 * notification state logged here.
 *
 * Usage:
 *   adb logcat BGModeDiag:* HostAppSound:* | sort -t= -k2 -n
 */
public class NotificationDiagnostics {

    /** Channel ID used by this plugin. */
    public static final String CHANNEL_ID = "cordova-plugin-background-mode-id";

    /**
     * Inspects and logs the notification configuration for diagnostics.
     * Called after makeNotification() builds a notification.
     *
     * @param context          Application context for accessing NotificationManager
     * @param notification     The built notification to inspect
     * @param settings         The JSON settings used to build it
     * @param deliveryMethod   How it was delivered: "startForeground" or "notify"
     */
    public static void logNotificationBuilt(Context context,
                                            Notification notification,
                                            org.json.JSONObject settings,
                                            String deliveryMethod)
    {
        boolean isSilent = settings != null && settings.optBoolean("silent", false);

        StringBuilder sb = new StringBuilder();
        sb.append("silent=").append(isSilent);
        sb.append(" delivery=").append(deliveryMethod);

        if (Build.VERSION.SDK_INT >= 26 && context != null) {
            appendChannelDiagnostics(context, sb);
        } else {
            sb.append(" channel=N/A(api<26)");
        }

        DiagnosticLogger.log("notification_built", sb.toString());
    }

    /**
     * Logs a notification update event.
     *
     * @param mode           "silent" or "visible"
     * @param action         "startForeground", "stopForeground", or "notify"
     */
    public static void logNotificationUpdate(String mode, String action) {
        DiagnosticLogger.log("notification_update",
                "mode=" + mode + " action=" + action);
    }

    /**
     * Appends notification channel diagnostics (API 26+ only).
     */
    @TargetApi(Build.VERSION_CODES.O)
    private static void appendChannelDiagnostics(Context context, StringBuilder sb) {
        try {
            NotificationManager nm = (NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);

            if (nm == null) {
                sb.append(" channel=error(no_manager)");
                return;
            }

            NotificationChannel channel = nm.getNotificationChannel(CHANNEL_ID);

            if (channel == null) {
                sb.append(" channel=").append(CHANNEL_ID);
                sb.append(" importance=NOT_FOUND");
                sb.append(" sound=null");
                return;
            }

            int importance = channel.getImportance();
            Uri sound = channel.getSound();

            sb.append(" channel=").append(CHANNEL_ID);
            sb.append(" importance=").append(importanceToString(importance));
            sb.append(" importanceLevel=").append(importance);
            sb.append(" sound=").append(sound != null ? sound.toString() : "null");
        } catch (Exception e) {
            sb.append(" channel=error(").append(e.getMessage()).append(")");
        }
    }

    /**
     * Converts importance int to human-readable string.
     */
    public static String importanceToString(int importance) {
        if (Build.VERSION.SDK_INT >= 26) {
            switch (importance) {
                case NotificationManager.IMPORTANCE_NONE:    return "NONE";
                case NotificationManager.IMPORTANCE_MIN:     return "MIN";
                case NotificationManager.IMPORTANCE_LOW:     return "LOW";
                case NotificationManager.IMPORTANCE_DEFAULT: return "DEFAULT";
                case NotificationManager.IMPORTANCE_HIGH:    return "HIGH";
                default: return "UNKNOWN(" + importance + ")";
            }
        }
        return "N/A(api<26)";
    }

    /**
     * Checks whether a given importance level would produce sound.
     * IMPORTANCE_DEFAULT and above produce sound; LOW and below do not.
     */
    public static boolean importanceProducesSound(int importance) {
        if (Build.VERSION.SDK_INT >= 26) {
            return importance >= NotificationManager.IMPORTANCE_DEFAULT;
        }
        return false;
    }
}
