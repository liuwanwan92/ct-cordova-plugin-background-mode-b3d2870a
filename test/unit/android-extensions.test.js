/**
 * android-extensions.test.js — Tests for Android-only methods.
 *
 * Documents that all Android methods pass null error callback (F2)
 * and that isScreenOff() is the only method with non-null success callback.
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('Android Extensions', function () {
    var mocks, plugin, execRecorder;

    describe('On Android platform', function () {
        beforeEach(function () {
            mocks = setupCordovaGlobals('Android');
            plugin = loadPluginModule(mocks, 'Android');
            execRecorder = mocks.execRecorder;

            // _pluginInitialize only runs when Cordova channels fire.
            // Fire up to onCordovaInfoReady to trigger initialization,
            // which sets _isAndroid=true and calls setDefaults (1 exec call).
            mocks.channelSystem.fireUpTo('onCordovaInfoReady');

            // Clear init-time exec calls so tests start with clean slate
            execRecorder.reset();
        });

        test('AX-01: disableWebViewOptimizations() calls exec with webview action', function () {
            plugin.disableWebViewOptimizations();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'webview');
            expect(calls).toHaveLength(1);
        });

        test('AX-02: disableBatteryOptimizations() calls exec with battery action', function () {
            plugin.disableBatteryOptimizations();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'battery');
            expect(calls).toHaveLength(1);
        });

        test('AX-03: moveToBackground() calls exec with background action', function () {
            plugin.moveToBackground();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'background');
            expect(calls).toHaveLength(1);
        });

        test('AX-04: moveToForeground() calls exec when active', function () {
            plugin._isActive = true;
            plugin.moveToForeground();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'foreground');
            expect(calls).toHaveLength(1);
        });

        test('AX-05: moveToForeground() skips when not active', function () {
            plugin._isActive = false;
            plugin.moveToForeground();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'foreground');
            expect(calls).toHaveLength(0);
        });

        test('AX-06: excludeFromTaskList() calls exec with tasklist action', function () {
            plugin.excludeFromTaskList();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'tasklist');
            expect(calls).toHaveLength(1);
        });

        test('AX-07: wakeUp() calls exec with wakeup action', function () {
            plugin.wakeUp();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'wakeup');
            expect(calls).toHaveLength(1);
        });

        test('AX-08: unlock() calls exec with unlock action', function () {
            plugin.unlock();

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'unlock');
            expect(calls).toHaveLength(1);
        });

        test('AX-09: isScreenOff() calls exec with dimmed action and passes callback', function () {
            var fn = jest.fn();
            plugin.isScreenOff(fn);

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'dimmed');
            expect(calls).toHaveLength(1);
            // isScreenOff is the ONLY method that passes a non-null success callback
            expect(calls[0].successCb).toBe(fn);
        });

        test('AX-10: openAppStartSettings() calls exec with appstart action', function () {
            plugin.openAppStartSettings(false);

            var calls = execRecorder.getCallsFor('BackgroundModeExt', 'appstart');
            expect(calls).toHaveLength(1);
        });

        test('AX-11: ALL Android-ext methods pass null error callback [F2]', function () {
            // Call every Android method
            plugin.disableWebViewOptimizations();
            plugin.disableBatteryOptimizations();
            plugin.moveToBackground();
            plugin._isActive = true;
            plugin.moveToForeground();
            plugin.excludeFromTaskList();
            plugin.wakeUp();
            plugin.unlock();
            plugin.isScreenOff(jest.fn());
            plugin.openAppStartSettings(false);

            // Every single call has null error callback
            expect(execRecorder.getNullErrorCallbackCount()).toBe(execRecorder.getCallCount());
        });

        test('AX-12: isScreenOff is the ONLY method with non-null success callback', function () {
            plugin.disableWebViewOptimizations();
            plugin.disableBatteryOptimizations();
            plugin.moveToBackground();
            plugin.excludeFromTaskList();
            plugin.wakeUp();
            plugin.unlock();

            // All non-isScreenOff methods have null success callback
            for (var i = 0; i < execRecorder.calls.length; i++) {
                expect(execRecorder.calls[i].successCb).toBeNull();
            }

            // isScreenOff passes actual function
            var fn = jest.fn();
            plugin.isScreenOff(fn);
            expect(execRecorder.calls[execRecorder.calls.length - 1].successCb).toBe(fn);
        });
    });

    describe('On non-Android platform', function () {
        beforeEach(function () {
            mocks = setupCordovaGlobals('browser');
            plugin = loadPluginModule(mocks, 'browser');
            execRecorder = mocks.execRecorder;
        });

        test('AX-13: Android methods are no-ops on browser', function () {
            plugin.disableWebViewOptimizations();
            plugin.disableBatteryOptimizations();
            plugin.moveToBackground();
            plugin.moveToForeground();
            plugin.excludeFromTaskList();
            plugin.wakeUp();
            plugin.unlock();
            plugin.openAppStartSettings(false);

            // No BackgroundModeExt exec calls at all
            var extCalls = execRecorder.getCallsFor('BackgroundModeExt');
            expect(extCalls).toHaveLength(0);
        });

        test('AX-14: isScreenOff() calls fn(undefined) on non-Android', function () {
            var fn = jest.fn();
            plugin.isScreenOff(fn);

            expect(fn).toHaveBeenCalledWith(undefined);
            // No exec call made
            expect(execRecorder.getCallsFor('BackgroundModeExt', 'dimmed')).toHaveLength(0);
        });
    });

    describe('overrideBackButton()', function () {
        test('AX-15: registers a backbutton event listener', function () {
            mocks = setupCordovaGlobals('Android');
            plugin = loadPluginModule(mocks, 'Android');

            plugin.overrideBackButton();

            expect(global.document.addEventListener).toHaveBeenCalledWith(
                'backbutton',
                expect.any(Function),
                false
            );
        });
    });
});
