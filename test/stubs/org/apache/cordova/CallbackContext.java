/*
 * Minimal stub of org.apache.cordova.CallbackContext for compilation.
 */

package org.apache.cordova;

public class CallbackContext {

    public void success() {}
    public void success(String message) {}
    public void success(org.json.JSONObject message) {}
    public void error(String message) {}
    public void error(int code) {}
    public void sendPluginResult(PluginResult result) {}
}
