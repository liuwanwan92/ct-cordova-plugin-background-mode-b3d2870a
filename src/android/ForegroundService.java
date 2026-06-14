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
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.app.NotificationChannel;

import org.json.JSONObject;

import static android.os.PowerManager.PARTIAL_WAKE_LOCK;

/**
 * Puts the service in a foreground state, where the system considers it to be
 * something the user is actively aware of and thus not a candidate for killing
 * when low on memory.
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

    // Notification channel id (Oreo+). Exposed so the diagnostics collector can read the
    // effective channel back.
    public static final String CHANNEL_ID = "cordova-plugin-background-mode-id";

    // The importance the plugin requests for the channel. IMPORTANCE_LOW is silent by
    // design; exposed so diagnostics can flag a mismatch with the channel's actual value.
    public static final int INTENDED_IMPORTANCE = NotificationManager.IMPORTANCE_LOW;

    // Log tag for the single structured diagnostics line.
    private static final String DIAG_TAG = "BGModeDiag";

    // How long after start we re-check (T1) whether the FG state actually survived.
    private static final long T1_DELAY_MS = 4000;

    // Binder given to clients
    private final IBinder binder = new ForegroundBinder();

    // Partial wake lock to prevent the app from going to sleep when locked
    private PowerManager.WakeLock wakeLock;

    // --- diagnostics state (no Activity refs; cleaned up in onDestroy) ---
    private Handler diagHandler;
    private Runnable t1Runnable;
    private boolean isDestroyed = false;
    private boolean lastIsSilent = false;
    private long onCreateElapsed = 0;
    // The "effectively foreground" reading captured at T0, carried into the T1 snapshot so
    // the classifier can detect "was foreground at T0, gone at T1" (torn down within window).
    private Boolean t0ForegroundEffective = null;
    // Set in onStartCommand: a null restart intent means the system recreated us (sticky).
    private boolean recreatedFromStickyRestart = false;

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
        keepAwake();
    }

    /**
     * No need to run headless on destroy.
     */
    @Override
    public void onDestroy()
    {
        isDestroyed = true;
        cancelT1Check();
        // A teardown line shows how long the service actually lived (dT0): a few seconds
        // suggests a system teardown; a long lifetime is a normal return to foreground.
        try { logDiagnostics(captureNow("teardown", null)); } catch (Throwable ignored) {}
        super.onDestroy();
        sleepWell();
    }

    /**
     * Prevent Android from stopping the background service automatically.
     */
    @Override
    public int onStartCommand (Intent intent, int flags, int startId) {
        // A null intent on (re)start after START_STICKY means the system recreated the
        // service following a kill — the "recycled then returned" scenario.
        recreatedFromStickyRestart = (intent == null);
        return START_STICKY;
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
        lastIsSilent        = isSilent;

        if (!isSilent) {
            try {
                startForeground(NOTIFICATION_ID, makeNotification());
            } catch (RuntimeException e) {
                // Record WHY foreground start failed (e.g. ForegroundServiceStartNotAllowed
                // on API31+, or a missing-permission SecurityException), emit one verdict,
                // then re-throw so runtime behaviour is unchanged.
                onCreateElapsed = SystemClock.elapsedRealtime();
                logDiagnostics(captureNow("T0", e.getClass().getSimpleName()));
                throw e;
            }
        }

        PowerManager pm = (PowerManager)getSystemService(POWER_SERVICE);

        wakeLock = pm.newWakeLock(
                PARTIAL_WAKE_LOCK, "backgroundmode:wakelock");

        wakeLock.acquire();

        // T0: snapshot the moment after start, remember the foreground reading, and schedule
        // the T1 re-check that actually decides sustainability.
        onCreateElapsed = SystemClock.elapsedRealtime();
        DiagnosticsSnapshot t0 = captureNow("T0", null);
        t0ForegroundEffective = t0.t1ForegroundEffective;
        logDiagnostics(t0);
        scheduleT1Check();
    }

    /**
     * Stop background mode.
     */
    private void sleepWell()
    {
        stopForeground(true);
        getNotificationManager().cancel(NOTIFICATION_ID);

        if (wakeLock != null) {
            wakeLock.release();
            wakeLock = null;
        }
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
        // use the class constant CHANNEL_ID for Oreo and higher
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

        return notification.build();
    }

    /**
     * Update the notification.
     *
     * @param settings The config settings
     */
    protected void updateNotification (JSONObject settings)
    {
        boolean isSilent = settings.optBoolean("silent", false);

        if (isSilent) {
            stopForeground(true);
            return;
        }

        Notification notification = makeNotification(settings);
        getNotificationManager().notify(NOTIFICATION_ID, notification);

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
     * Capture a snapshot of OS-observable state now and decorate it with the lifecycle
     * facts the service owns (sticky restart, toggle cadence, time since start).
     *
     * @param phase        "T0" | "T1" | "teardown"
     * @param startFgError simple class name of a startForeground() exception, or null
     */
    private DiagnosticsSnapshot captureNow(String phase, String startFgError)
    {
        DiagnosticsSnapshot s = ServiceDiagnostics.capture(
                this, wakeLock, lastIsSilent, CHANNEL_ID, INTENDED_IMPORTANCE, startFgError, phase);

        s.recreatedFromStickyRestart = recreatedFromStickyRestart;

        int tc     = BackgroundMode.getTransitionCount();
        long last  = BackgroundMode.getLastTransitionElapsedRealtime();
        long now   = SystemClock.elapsedRealtime();
        long since = (last > 0) ? (now - last) : -1;

        s.transitions           = tc;
        s.msSinceLastTransition = since;
        s.rapidToggle           = (tc >= 3 && since >= 0 && since <= 1500);
        s.dT0Ms                 = (onCreateElapsed > 0) ? (now - onCreateElapsed) : 0;
        return s;
    }

    /**
     * Classify a snapshot and emit the single structured BGModeDiag line. Best-effort: a
     * diagnostic must never affect the service.
     */
    private void logDiagnostics(DiagnosticsSnapshot s)
    {
        try {
            DiagnosticsClassifier.Result r = DiagnosticsClassifier.classify(s);
            Log.i(DIAG_TAG, s.toLogString() + " " + r.toLogFragment());
        } catch (Throwable ignored) {
            // swallow — diagnostics are observability only
        }
    }

    /**
     * Schedule the T1 re-check. Sustainability is judged here, not at T0, so a service that
     * started and was torn down within seconds is caught. Holds no Activity reference and is
     * cancelled in onDestroy to avoid leaking the service.
     */
    private void scheduleT1Check()
    {
        if (diagHandler == null) {
            diagHandler = new Handler(Looper.getMainLooper());
        }
        cancelT1Check();
        t1Runnable = new Runnable() {
            @Override public void run() {
                if (isDestroyed) return;
                DiagnosticsSnapshot t1 = captureNow("T1", null);
                t1.t0ForegroundEffective = t0ForegroundEffective;
                logDiagnostics(t1);
            }
        };
        diagHandler.postDelayed(t1Runnable, T1_DELAY_MS);
    }

    private void cancelT1Check()
    {
        if (diagHandler != null && t1Runnable != null) {
            diagHandler.removeCallbacks(t1Runnable);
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
