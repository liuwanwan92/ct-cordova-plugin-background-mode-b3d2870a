/*
 * Minimal stub of org.apache.cordova.PluginResult for compilation.
 */

package org.apache.cordova;

public class PluginResult {

    public enum Status {
        OK,
        ERROR,
        NO_RESULT
    }

    private final Status status;
    private final String message;

    public PluginResult(Status status) {
        this.status = status;
        this.message = null;
    }

    public PluginResult(Status status, String message) {
        this.status = status;
        this.message = message;
    }

    public PluginResult(Status status, boolean value) {
        this.status = status;
        this.message = String.valueOf(value);
    }

    public Status getStatus() { return status; }
    public String getMessage() { return message; }
}
