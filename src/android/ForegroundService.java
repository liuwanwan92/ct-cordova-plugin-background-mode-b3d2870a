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

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.app.NotificationChannel;

import org.json.JSONObject;

import static android.os.PowerManager.PARTIAL_WAKE_LOCK;

/**
 * Puts the service in a foreground state, where the system considers it to be
 * something the user is actively aware of and thus not a candidate for killing
 * when low on memory.
 *
 * Enhanced with state tracking and diagnostic logging to distinguish
 * "service genuinely running" from "notification residual".
 */
public class ForegroundService extends Service {

    // Fixed ID for the 'foreground' notification
    public static final int NOTIFICATION_ID = -574543954;

    // Default title of the background notification
    private static final String NOTIFICATION_TITLE =
            "App is running in background";

    // Default text of the background notification
    private static final String NOTIFICATION_TEXT =
            "Doing heavy tasks.";

    // Default icon of the background notification
    private static final String NOTIFICATION_ICON = "icon";

    // Binder given to clients
    private final IBinder binder = new ForegroundBinder();

    // Partial wake lock to prevent the app from going to sleep when locked
    private PowerManager.WakeLock wakeLock;

    // Tracks whether startForeground() has been successfully called.
    // This is the key flag that distinguishes "service genuinely in foreground"
    // from "notification residual" — the notification may still be visible
    // even after the service dies, but foregroundStarted will be false.
    private boolean foregroundStarted = false;

    /**
     * Allow clients to call on to the service.
     */
    @Override
    public IBinder onBind (Intent intent) {
        return binder;
    }

    /**
     * Class used for the client Binder.  Because we know this service always
     * runs in the same process as its clients, we don't need to deal with IPC.
     */
    class ForegroundBinder extends Binder
    {
        ForegroundService getService()
        {
            // Return this instance of ForegroundService
            // so clients can call public methods
            return ForegroundService.this;
        }
    }

    /**
     * Put the service in a foreground state to prevent app from being killed
     * by the OS.
     */
    @Override
    public void onCreate()
    {
        super.onCreate();
        DiagnosticLogger.log("service_created", "class=ForegroundService");
        keepAwake();
    }

    /**
     * No need to run headless on destroy.
     */
    @Override
    public void onDestroy()
    {
        super.onDestroy();
        DiagnosticLogger.log("service_destroyed", "class=ForegroundService");
        sleepWell();
    }

    /**
     * Prevent Android from stopping the background service automatically.
     * Also handles START_STICKY restart scenario where intent is null.
     */
    @Override
    public int onStartCommand (Intent intent, int flags, int startId) {
        if (intent == null) {
            // START_STICKY restart: system killed the service and is recreating it.
            // The original intent is lost, so we need to re-initialize from scratch.
            ServiceStateManager.getInstance().transition(
                    ServiceState.STICKY_RESTART,
                    "system_restart startId=" + startId);
            DiagnosticLogger.log("sticky_restart",
                    "intent=null startId=" + startId);

            // Re-initialize foreground state and wakelock.
            // keepAwake() is idempotent — it checks foregroundStarted before
            // calling startForeground again, but since the service was recreated
            // by the system, foregroundStarted is false at this point.
            keepAwake();
        } else {
            DiagnosticLogger.log("start_command",
                    "flags=" + flags + " startId=" + startId);
        }
        return START_STICKY;
    }

    /**
     * Called when the user removes this service's task from the recent list.
     * Logs the event for diagnostics — the service may be killed after this.
     */
    @Override
    public void onTaskRemoved (Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        DiagnosticLogger.log("task_removed",
                "state=" + ServiceStateManager.getInstance().getCurrentState());
    }

    /**
     * Put the service in a foreground state to prevent app from being killed
     * by the OS.
     */
    @SuppressLint("WakelockTimeout")
    private void keepAwake()
    {
        JSONObject settings = BackgroundMode.getSettings();
        boolean isSilent    = settings.optBoolean("silent", false);

        if (!isSilent) {
            startForeground(NOTIFICATION_ID, makeNotification());
            foregroundStarted = true;
            ServiceStateManager.getInstance().setForegroundStarted(true);
            NotificationDiagnostics.logNotificationBuilt(
                    this, null, settings, "startForeground");
        } else {
            DiagnosticLogger.log("keep_awake_silent",
                    "foregroundStarted=false");
        }

        PowerManager pm = (PowerManager)getSystemService(POWER_SERVICE);

        wakeLock = pm.newWakeLock(
                PARTIAL_WAKE_LOCK, "backgroundmode:wakelock");

        wakeLock.acquire();
        ServiceStateManager.getInstance().setWakeLockHeld(true);

        DiagnosticLogger.log("keep_awake",
                "silent=" + isSilent
                + " foregroundStarted=" + foregroundStarted
                + " wakeLockHeld=true");
    }

    /**
     * Stop background mode.
     */
    private void sleepWell()
    {
        stopForeground(true);
        foregroundStarted = false;
        ServiceStateManager.getInstance().setForegroundStarted(false);

        getNotificationManager().cancel(NOTIFICATION_ID);

        if (wakeLock != null) {
            wakeLock.release();
            wakeLock = null;
        }
        ServiceStateManager.getInstance().setWakeLockHeld(false);

        DiagnosticLogger.log("sleep_well",
                "foregroundStarted=false wakeLockHeld=false");
    }

    /**
     * Create a notification as the visible part to be able to put the service
     * in a foreground state by using the default settings.
     */
    private Notification makeNotification()
    {
        return makeNotification(BackgroundMode.getSettings());
    }

    /**
     * Create a notification as the visible part to be able to put the service
     * in a foreground state.
     *
     * @param settings The config settings
     */
    private Notification makeNotification (JSONObject settings)
    {
        // use channelid for Oreo and higher
        String CHANNEL_ID = NotificationDiagnostics.CHANNEL_ID;
        if(Build.VERSION.SDK_INT >= 26){
        // The user-visible name of the channel.
        CharSequence name = "cordova-plugin-background-mode";
        // The user-visible description of the channel.
        String description = "cordova-plugin-background-moden notification";

        int importance = NotificationManager.IMPORTANCE_LOW;

        NotificationChannel mChannel = new NotificationChannel(CHANNEL_ID, name,importance);

        // Configure the notification channel.
        mChannel.setDescription(description);

        getNotificationManager().createNotificationChannel(mChannel);
        }
        String title    = settings.optString("title", NOTIFICATION_TITLE);
        String text     = settings.optString("text", NOTIFICATION_TEXT);
        boolean bigText = settings.optBoolean("bigText", false);

        Context context = getApplicationContext();
        String pkgName  = context.getPackageName();
        Intent intent   = context.getPackageManager()
                .getLaunchIntentForPackage(pkgName);

        Notification.Builder notification = new Notification.Builder(context)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setSmallIcon(getIconResId(settings));

        if(Build.VERSION.SDK_INT >= 26){
                   notification.setChannelId(CHANNEL_ID);
        }

        if (settings.optBoolean("hidden", true)) {
            notification.setPriority(Notification.PRIORITY_MIN);
        }

        if (bigText || text.contains("\n")) {
            notification.setStyle(
                    new Notification.BigTextStyle().bigText(text));
        }

        setColor(notification, settings);

        if (intent != null && settings.optBoolean("resume")) {
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;

            if (android.os.Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags | PendingIntent.FLAG_MUTABLE;
            }

            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent contentIntent = PendingIntent.getActivity(
                    context, NOTIFICATION_ID, intent, flags);


            notification.setContentIntent(contentIntent);
        }

        Notification built = notification.build();

        // Log notification diagnostics
        NotificationDiagnostics.logNotificationBuilt(
                context, built, settings, "built");

        return built;
    }

    /**
     * Update the notification.
     *
     * FIX: When transitioning from silent to non-silent mode, this method
     * now calls startForeground() instead of only notify(). Previously,
     * if the service was in silent mode (no startForeground called),
     * switching to non-silent would only post a notification without
     * restoring foreground protection — leaving the service vulnerable
     * to being killed by the system.
     *
     * @param settings The config settings
     */
    protected void updateNotification (JSONObject settings)
    {
        boolean isSilent = settings.optBoolean("silent", false);

        if (isSilent) {
            stopForeground(true);
            foregroundStarted = false;
            ServiceStateManager.getInstance().setForegroundStarted(false);
            NotificationDiagnostics.logNotificationUpdate("silent", "stopForeground");
            return;
        }

        Notification notification = makeNotification(settings);

        if (!foregroundStarted) {
            // Was previously in silent mode — need to restore foreground protection
            startForeground(NOTIFICATION_ID, notification);
            foregroundStarted = true;
            ServiceStateManager.getInstance().setForegroundStarted(true);
            NotificationDiagnostics.logNotificationUpdate("visible", "startForeground");
        } else {
            // Already in foreground — just update the notification content
            getNotificationManager().notify(NOTIFICATION_ID, notification);
            NotificationDiagnostics.logNotificationUpdate("visible", "notify");
        }
    }

    /**
     * Returns whether startForeground() has been called and the service
     * is genuinely in the foreground state. This is the authoritative check
     * for "is the foreground service actually running" — as opposed to
     * just checking if the notification is visible.
     */
    public boolean isForegroundStarted() {
        return foregroundStarted;
    }

    /**
     * Returns whether the wake lock is currently held.
     */
    public boolean isWakeLockHeld() {
        return wakeLock != null && wakeLock.isHeld();
    }

    /**
     * Retrieves the resource ID of the app icon.
     *
     * @param settings A JSON dict containing the icon name.
     */
    private int getIconResId (JSONObject settings)
    {
        String icon = settings.optString("icon", NOTIFICATION_ICON);

        int resId = getIconResId(icon, "mipmap");

        if (resId == 0) {
            resId = getIconResId(icon, "drawable");
        }

        return resId;
    }

    /**
     * Retrieve resource id of the specified icon.
     *
     * @param icon The name of the icon.
     * @param type The resource type where to look for.
     *
     * @return The resource id or 0 if not found.
     */
    private int getIconResId (String icon, String type)
    {
        Resources res  = getResources();
        String pkgName = getPackageName();

        int resId = res.getIdentifier(icon, type, pkgName);

        if (resId == 0) {
            resId = res.getIdentifier("icon", type, pkgName);
        }

        return resId;
    }

    /**
     * Set notification color if its supported by the SDK.
     *
     * @param notification A Notification.Builder instance
     * @param settings A JSON dict containing the color definition (red: FF0000)
     */
    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private void setColor (Notification.Builder notification, JSONObject settings)
    {

        String hex = settings.optString("color", null);

        if (Build.VERSION.SDK_INT < 21 || hex == null)
            return;

        try {
            int aRGB = Integer.parseInt(hex, 16) + 0xFF000000;
            notification.setColor(aRGB);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Returns the shared notification service manager.
     */
    private NotificationManager getNotificationManager()
    {
        return (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    }
}
