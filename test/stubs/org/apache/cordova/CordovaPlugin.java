/*
 * Minimal stub of org.apache.cordova.CordovaPlugin for compilation.
 * This is NOT the real Cordova API — just enough to compile the plugin
 * source files outside of a Cordova project.
 */

package org.apache.cordova;

import android.app.Activity;

public class CordovaPlugin {

    public CordovaInterface cordova;
    public CordovaWebView webView;

    public boolean execute(String action, org.json.JSONArray args,
                           CallbackContext callbackContext) {
        return false;
    }

    public void onPause(boolean multitasking) {}
    public void onResume(boolean multitasking) {}
    public void onStop() {}
    public void onDestroy() {}
    public void onStart() {}
    public void onReset() {}

    public Activity getActivity() {
        return cordova != null ? cordova.getActivity() : null;
    }
}
