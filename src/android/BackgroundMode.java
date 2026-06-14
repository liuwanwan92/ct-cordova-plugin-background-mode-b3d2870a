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

import org.apache.cordova.CallbackContext;
import org.apache.cordova.CordovaPlugin;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

import de.appplant.cordova.plugin.background.BackgroundModeState.Effect;
import de.appplant.cordova.plugin.background.ForegroundService.ForegroundBinder;

import static android.content.Context.BIND_AUTO_CREATE;
import static de.appplant.cordova.plugin.background.BackgroundModeExt.clearKeyguardFlags;

/**
 * Thin Cordova adapter around {@link BackgroundModeState}. It translates action
 * dispatch ({@code enable}/{@code disable}) and Android lifecycle callbacks
 * ({@code onPause}/{@code onResume}) into state-machine inputs, executes the
 * {@link Effect}s the state machine returns, and feeds the operation results
 * back in. All decision/ordering/threading logic lives in the (Android-free,
 * unit-tested) state machine; this class only performs the side effects.
 */
public class BackgroundMode extends CordovaPlugin {

    // All decision, ordering and thread-safety logic lives here.
    private final BackgroundModeState state = new BackgroundModeState();

    // Default settings for the notification
    private static JSONObject defaultSettings = new JSONObject();

    // Service that keeps the app awake
    private ForegroundService service;

    // Used to (un)bind the service to with the activity
    private final ServiceConnection connection = new ServiceConnection()
    {
        @Override
        public void onServiceConnected (ComponentName name, IBinder service)
        {
            ForegroundBinder binder = (ForegroundBinder) service;
            BackgroundMode.this.service = binder.getService();
        }

        @Override
        public void onServiceDisconnected (ComponentName name)
        {
            BackgroundMode.this.service = null;
            applyAll(state.onServiceLost());
        }
    };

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
    public boolean execute (String action, JSONArray args,
                            CallbackContext callback)
    {
        boolean validAction = true;

        switch (action)
        {
            case "configure":
                configure(args.optJSONObject(0), args.optBoolean(1));
                break;
            case "enable":
                applyAll(state.setEnabled(true));
                break;
            case "disable":
                applyAll(state.setEnabled(false));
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

    /**
     * Called when the system is about to start resuming a previous activity.
     *
     * @param multitasking Flag indicating if multitasking is turned on for app.
     */
    @Override
    public void onPause(boolean multitasking)
    {
        try {
            applyAll(state.enterBackground());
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
    public void onResume (boolean multitasking)
    {
        applyAll(state.enterForeground());
    }

    /**
     * Called when the activity will be destroyed.
     */
    @Override
    public void onDestroy()
    {
        // Disabling tears down the service if it is currently bound.
        applyAll(state.setEnabled(false));
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    /**
     * Update the default settings and configure the notification.
     *
     * @param settings The settings
     * @param update A truthy value means to update the running service.
     */
    private void configure(JSONObject settings, boolean update)
    {
        if (update) {
            updateNotification(settings);
        } else {
            setDefaultSettings(settings);
        }
    }

    /**
     * Update the default settings for the notification.
     *
     * @param settings The new default settings
     */
    private void setDefaultSettings(JSONObject settings)
    {
        defaultSettings = settings;
    }

    /**
     * Returns the settings for the new/updated notification.
     */
    static JSONObject getSettings () {
        return defaultSettings;
    }

    /**
     * Update the notification.
     *
     * @param settings The config settings
     */
    private void updateNotification(JSONObject settings)
    {
        if (state.isBound() && service != null) {
            service.updateNotification(settings);
        }
    }

    /**
     * Executes the side effects decided by the state machine, in order. Effects
     * that produce follow-up state (START/STOP) feed their result straight back
     * into the state machine, which may in turn return more effects.
     *
     * @param effects The ordered list of effects to perform.
     */
    private void applyAll(List<Effect> effects)
    {
        for (Effect effect : effects) {
            switch (effect) {
                case START:
                    doStart();
                    break;
                case STOP:
                    doStop(true);
                    break;
                case STOP_SILENT:
                    doStop(false);
                    break;
                case FIRE_ACTIVATE:
                    fireEvent("activate", true, null);
                    break;
                case FIRE_DEACTIVATE:
                    fireEvent("deactivate", false, null);
                    break;
                case FIRE_FAILURE:
                    fireEvent("failure", false, BackgroundModeState.jsString(state.getLastError()));
                    break;
            }
        }
    }

    /**
     * Bind the activity to the background service and put it into a foreground
     * state. The bind result is reported back to the state machine, which
     * decides whether to emit {@code activate} (success) or {@code failure}.
     */
    private void doStart()
    {
        Activity context = cordova.getActivity();
        Intent intent    = new Intent(context, ForegroundService.class);

        try {
            context.bindService(intent, connection, BIND_AUTO_CREATE);
            context.startService(intent);
            applyAll(state.onStartResult(true, null));
        } catch (Exception e) {
            applyAll(state.onStartResult(false, e.getMessage()));
        }
    }

    /**
     * Unbind the activity from the background service and stop it. Guarded so a
     * failed unbind can never leave the state machine wedged; the result is fed
     * back regardless.
     *
     * @param fireEvents true for a normal stop (emit deactivate/failure), false
     *                   to silently undo a bind that is no longer wanted.
     */
    private void doStop(boolean fireEvents)
    {
        Activity context = cordova.getActivity();
        Intent intent    = new Intent(context, ForegroundService.class);

        try {
            context.unbindService(connection);
            context.stopService(intent);
            applyAll(state.onStopResult(true, null, fireEvents));
        } catch (Exception e) {
            applyAll(state.onStopResult(false, e.getMessage(), fireEvents));
        }
    }

    /**
     * Fire an event inside the web view. The active flag travels in the same
     * JS snippet as the event, so the state reported to JS stays consistent.
     *
     * @param event  The name of the event (activate/deactivate/failure).
     * @param active The value passed to {@code _setActive}.
     * @param params Optional, already-JS-ready argument string (or null).
     */
    private void fireEvent (String event, boolean active, String params)
    {
        final String js = BackgroundModeState.buildEventJs(event, active, params);

        cordova.getActivity().runOnUiThread(() -> webView.loadUrl("javascript:" + js));
    }
}
