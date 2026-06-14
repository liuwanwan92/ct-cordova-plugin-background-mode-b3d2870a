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

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.util.Log;

import org.apache.cordova.CallbackContext;
import org.apache.cordova.CordovaPlugin;
import org.json.JSONArray;
import org.json.JSONObject;

import de.appplant.cordova.plugin.background.ForegroundService.ForegroundBinder;

import static android.content.Context.BIND_AUTO_CREATE;
import static de.appplant.cordova.plugin.background.BackgroundModeExt.clearKeyguardFlags;

/**
 * Cordova bridge for the background-mode plugin.
 *
 * <p>All state-transition decisions are delegated to
 * {@link BackgroundModeStateMachine}; this class only performs the
 * Android-side effects (bind/unbind service, fire JS events) that the
 * state machine prescribes.</p>
 */
public class BackgroundMode extends CordovaPlugin {

    /** Diagnostic log tag — filter with {@code adb logcat -s BackgroundMode}. */
    private static final String TAG = "BackgroundMode";

    /** JS namespace used when evaluating event callbacks in the WebView. */
    private static final String JS_NAMESPACE = "cordova.plugins.backgroundMode";

    /** Default settings for the notification (shared with ForegroundService). */
    private static JSONObject defaultSettings = new JSONObject();

    /** The state machine that owns all transition logic. */
    private final BackgroundModeStateMachine state = new BackgroundModeStateMachine();

    /** Reference to the bound foreground service (null until connected). */
    private ForegroundService service;

    /**
     * The bind-generation that was captured when {@code bindService}
     * was last called.  Used to validate async {@code onServiceConnected}
     * callbacks against the state machine's current generation.
     */
    private int pendingGeneration;

    // ── service connection ──────────────────────────────────────────

    private final ServiceConnection connection = new ServiceConnection()
    {
        @Override
        public void onServiceConnected (ComponentName name, IBinder binder)
        {
            int gen = pendingGeneration;

            LOG.d(TAG, "onServiceConnected gen=" + gen
                    + " currentGen=" + state.getBindGeneration());

            BackgroundModeStateMachine.Result r =
                    state.onServiceConnected(gen);

            if (r.fireActivate) {
                service = ((ForegroundBinder) binder).getService();
            }

            handleResult(r);
        }

        @Override
        public void onServiceDisconnected (ComponentName name)
        {
            LOG.d(TAG, "onServiceDisconnected");
            service = null;
            handleResult(state.onServiceDisconnected());
        }
    };

    // ── Cordova plugin API ──────────────────────────────────────────

    /**
     * Executes the request.
     *
     * @param action   The action to execute.
     * @param args     The exec() arguments.
     * @param callback The callback context used when
     *                 calling back into JavaScript.
     *
     * @return Returning false results in a "MethodNotFound" error.
     */
    @Override
    public synchronized boolean execute (String action, JSONArray args,
                                         CallbackContext callback)
    {
        boolean validAction = true;

        switch (action)
        {
            case "configure":
                configure(args.optJSONObject(0), args.optBoolean(1));
                break;
            case "enable":
                LOG.d(TAG, "execute: enable");
                handleResult(state.enable());
                break;
            case "disable":
                LOG.d(TAG, "execute: disable");
                handleResult(state.disable());
                break;
            default:
                validAction = false;
        }

        if (validAction) {
            callback.success();
        } else {
            callback.error("Invalid action: " + action);
        }

        return validAction;
    }

    // ── lifecycle callbacks ─────────────────────────────────────────

    /**
     * Called when the system is about to start resuming a previous activity.
     *
     * @param multitasking Flag indicating if multitasking is turned on for app.
     */
    @Override
    public synchronized void onPause (boolean multitasking)
    {
        LOG.d(TAG, "onPause");

        try {
            handleResult(state.pause());
        } finally {
            clearKeyguardFlags(cordova.getActivity());
        }
    }

    /**
     * Called when the activity is no longer visible to the user.
     */
    @Override
    public void onStop () {
        clearKeyguardFlags(cordova.getActivity());
    }

    /**
     * Called when the activity will start interacting with the user.
     *
     * @param multitasking Flag indicating if multitasking is turned on for app.
     */
    @Override
    public synchronized void onResume (boolean multitasking)
    {
        LOG.d(TAG, "onResume");
        handleResult(state.resume());
    }

    /**
     * Called when the activity will be destroyed.
     */
    @Override
    public synchronized void onDestroy()
    {
        LOG.d(TAG, "onDestroy");
        handleResult(state.resetAll());

        try {
            android.os.Process.killProcess(android.os.Process.myPid());
        } catch (Exception ignored) {
            // best-effort
        }
    }

    // ── notification configuration ──────────────────────────────────

    /**
     * Update the default settings and configure the notification.
     *
     * @param settings The settings
     * @param update A truthy value means to update the running service.
     */
    private void configure (JSONObject settings, boolean update)
    {
        if (update) {
            updateNotification(settings);
        } else {
            setDefaultSettings(settings);
        }
    }

    private void setDefaultSettings (JSONObject settings)
    {
        defaultSettings = settings;
    }

    /**
     * Returns the settings for the new/updated notification.
     * Package-private — called by {@link ForegroundService}.
     */
    static JSONObject getSettings () {
        return defaultSettings;
    }

    private void updateNotification (JSONObject settings)
    {
        if (state.isServiceBound() && service != null) {
            service.updateNotification(settings);
        }
    }

    // ── result handling ─────────────────────────────────────────────

    /**
     * Executes the Android-side effects prescribed by a state-machine
     * result: bind/unbind the service and fire JS events.
     */
    private void handleResult (BackgroundModeStateMachine.Result r)
    {
        if (r == null) return;

        if (r.doStartService) {
            doBindService();
        }

        if (r.fireActivate) {
            fireEvent("activate", null);
        }

        if (r.fireDeactivate) {
            fireEvent("deactivate", null);
        }

        if (r.fireFailure) {
            fireEvent("failure",
                    r.failureMessage != null
                            ? "'" + r.failureMessage + "'"
                            : "'unknown'");
        }

        if (r.doStopService) {
            doUnbindService();
        }
    }

    // ── Android service management ──────────────────────────────────

    /**
     * Bind the activity to the foreground service.
     */
    private void doBindService()
    {
        Activity context = cordova.getActivity();
        Intent intent    = new Intent(context, ForegroundService.class);

        pendingGeneration = state.getBindGeneration();

        LOG.d(TAG, "bindService gen=" + pendingGeneration);

        try {
            boolean bound = context.bindService(intent, connection, BIND_AUTO_CREATE);

            if (!bound) {
                LOG.w(TAG, "bindService returned false gen="
                        + pendingGeneration);
                handleResult(state.onBindFailure(
                        "bindService returned false"));
                return;
            }

            context.startService(intent);
        } catch (Exception e) {
            LOG.w(TAG, "bindService exception gen=" + pendingGeneration
                    + ": " + e.getMessage());
            handleResult(state.onBindFailure(
                    e.getMessage() != null ? e.getMessage() : "unknown"));
        }
    }

    /**
     * Unbind and stop the foreground service.
     */
    private void doUnbindService()
    {
        Activity context = cordova.getActivity();
        Intent intent    = new Intent(context, ForegroundService.class);

        LOG.d(TAG, "unbindService");

        try {
            context.unbindService(connection);
        } catch (Exception e) {
            LOG.w(TAG, "unbindService exception: " + e.getMessage());
        }

        try {
            context.stopService(intent);
        } catch (Exception e) {
            LOG.w(TAG, "stopService exception: " + e.getMessage());
        }

        service = null;
    }

    // ── JS event dispatch ───────────────────────────────────────────

    /**
     * Fire an event inside the WebView.  The format is kept
     * byte-compatible with the original plugin so that existing JS
     * listeners continue to work unchanged.
     *
     * @param eventName one of "activate", "deactivate", "failure"
     * @param params    optional JS-literal parameter string (may be null)
     */
    private void fireEvent (String eventName, String params)
    {
        boolean active = "activate".equals(eventName);

        // Build the JS string in the same three-step format as the
        // original plugin so the output is byte-identical (including
        // whitespace) and existing JS listeners are unaffected.
        String str = String.format("%s._setActive(%b)",
                JS_NAMESPACE, active);

        str = String.format("%s;%s.on('%s', %s)",
                str, JS_NAMESPACE, eventName, params);

        str = String.format("%s;%s.fireEvent('%s',%s);",
                str, JS_NAMESPACE, eventName, params);

        LOG.d(TAG, "fireEvent: " + eventName
                + " active=" + active
                + " gen=" + state.getBindGeneration()
                + " bound=" + state.isServiceBound()
                + " disabled=" + state.isDisabled()
                + " bg=" + state.isInBackground());

        final String jsCode = str;

        cordova.getActivity().runOnUiThread(
                () -> webView.loadUrl("javascript:" + jsCode));
    }
}
