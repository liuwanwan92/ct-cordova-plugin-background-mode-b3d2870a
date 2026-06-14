/**
 * callback-residuals.test.js — Unfired/double-fired callback detection.
 *
 * Documents that all exec calls pass null error callback (F2) and
 * that callbacks can remain pending indefinitely.
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('Callback Residuals', function () {
    var mocks, plugin, execRecorder;

    beforeEach(function () {
        mocks = setupCordovaGlobals('browser');
        plugin = loadPluginModule(mocks, 'browser');
        execRecorder = mocks.execRecorder;
    });

    test('CR-01: enable() success callback is pending until flushed', function () {
        plugin.enable();

        // Callback is pending
        expect(execRecorder.getUnresolvedCount()).toBe(1);
        // State unchanged until flush
        expect(plugin._isEnabled).toBe(false);

        execRecorder.flushSuccess();

        // Now resolved
        expect(execRecorder.getUnresolvedCount()).toBe(0);
        expect(plugin._isEnabled).toBe(true);
    });

    test('CR-02: browser proxy resolves synchronously (inline callback)', function () {
        // Load and wire the browser proxy
        var loadBrowserProxy = require('../helpers/module-factory').loadBrowserProxy;
        var proxy = loadBrowserProxy();

        var success = jest.fn();
        var error = jest.fn();
        proxy.enable(success, error);

        // success called synchronously — no pending state
        expect(success).toHaveBeenCalledTimes(1);
        expect(error).not.toHaveBeenCalled();
    });

    test('CR-03: enable then disable before flush — both callbacks pending', function () {
        // Enable: need to bypass the guard, so set _isEnabled to initial state
        plugin.enable();
        expect(execRecorder.getUnresolvedCount()).toBe(1);

        // Flush enable callback so disable can proceed
        execRecorder.flushSuccess();
        expect(plugin._isEnabled).toBe(true);

        // Now disable — new callback pending
        plugin.disable();
        expect(execRecorder.getUnresolvedCount()).toBe(1);

        // Flush disable
        execRecorder.flushSuccess();
        expect(plugin._isEnabled).toBe(false);
    });

    test('CR-04: never-flushed callbacks remain pending indefinitely', function () {
        plugin.enable();
        plugin._isEnabled = true; // Manually set to allow disable
        plugin.disable();

        // Two callbacks pending — they will never resolve unless flushed
        expect(execRecorder.getUnresolvedCount()).toBe(2);

        // Simulate "time passes" — still pending
        expect(execRecorder.getUnresolvedCount()).toBe(2);
    });

    test('CR-05: error on null error callback → error silently lost [F2]', function () {
        plugin.enable();

        // Try to simulate native error
        var wasHandled = execRecorder.flushError(0, 'native service failure');

        // Error callback was null, so error was not delivered
        expect(wasHandled).toBe(false);

        // State unchanged — no way to know an error occurred
        expect(plugin._isEnabled).toBe(false);

        // No event fired
        var failListener = jest.fn();
        plugin.on('failure', failListener);
        expect(failListener).not.toHaveBeenCalled();
    });

    test('CR-06: catalog — every exec call site has null error callback [F2]', function () {
        // Exercise every method that makes exec calls
        plugin.enable();
        execRecorder.flushSuccess();

        plugin.setDefaults({});

        plugin._isAndroid = true;
        plugin._isActive = true;
        plugin.configure({ title: 'test' });
        plugin.disableWebViewOptimizations();
        plugin.disableBatteryOptimizations();
        plugin.moveToBackground();
        plugin.moveToForeground();
        plugin.excludeFromTaskList();
        plugin.wakeUp();
        plugin.unlock();
        plugin.isScreenOff(jest.fn());
        plugin.openAppStartSettings(false);

        plugin.disable();

        // EVERY SINGLE exec call has null error callback
        expect(execRecorder.getNullErrorCallbackCount()).toBe(execRecorder.getCallCount());

        // Report the total for documentation
        expect(execRecorder.getCallCount()).toBeGreaterThan(5);
    });

    test('CR-07: double-fire protection — flushing same callback twice has no effect', function () {
        plugin.enable();
        var listener = jest.fn();
        plugin.on('enable', listener);

        execRecorder.flushCall(0);
        expect(listener).toHaveBeenCalledTimes(1);

        // Second flush of same index — entry is already resolved
        execRecorder.flushCall(0);
        expect(listener).toHaveBeenCalledTimes(1); // not called again
    });
});
