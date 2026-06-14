/**
 * enable-disable.test.js — Tests for enable() and disable() flows.
 *
 * Covers exec bridge interaction, state transitions, event firing,
 * and documents the null error callback convention deviation (F2).
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('enable() / disable()', function () {
    var mocks, plugin, execRecorder;

    beforeEach(function () {
        mocks = setupCordovaGlobals('browser');
        plugin = loadPluginModule(mocks, 'browser');
        execRecorder = mocks.execRecorder;
    });

    // --- enable() ---

    describe('enable()', function () {
        test('ED-01: calls cordova.exec with correct service and action', function () {
            plugin.enable();

            expect(global.cordova.exec).toHaveBeenCalledTimes(1);
            var callArgs = global.cordova.exec.mock.calls[0];
            expect(callArgs[2]).toBe('BackgroundMode');
            expect(callArgs[3]).toBe('enable');
            expect(callArgs[4]).toEqual([]);
        });

        test('ED-02: success callback sets _isEnabled to true', function () {
            plugin.enable();
            // Before flush, _isEnabled is still initial value (false)
            expect(plugin._isEnabled).toBe(false);

            execRecorder.flushSuccess();
            // After flush, callback has set _isEnabled to true
            expect(plugin._isEnabled).toBe(true);
        });

        test('ED-03: success callback fires the "enable" event', function () {
            var listener = jest.fn();
            plugin.on('enable', listener);

            plugin.enable();
            expect(listener).not.toHaveBeenCalled();

            execRecorder.flushSuccess();
            expect(listener).toHaveBeenCalledTimes(1);
        });

        test('ED-04: returns early when already enabled (no extra exec call)', function () {
            // Enable and flush to set _isEnabled = true
            plugin.enable();
            execRecorder.flushSuccess();
            expect(plugin._isEnabled).toBe(true);

            // Second call should return early
            plugin.enable();
            // Only 1 exec call total (from the first enable)
            expect(execRecorder.getCallCount()).toBe(1);
        });

        test('ED-05: error callback is null [F2]', function () {
            plugin.enable();

            var entry = execRecorder.calls[0];
            expect(entry.errorCb).toBeNull();
        });

        test('ED-06: simulated native error is silently swallowed [F2]', function () {
            plugin.enable();

            // Try to simulate error — errorCb is null, so error is lost
            var wasHandled = execRecorder.flushError(0, 'native failure');
            expect(wasHandled).toBe(false);

            // State unchanged
            expect(plugin._isEnabled).toBe(false);
        });
    });

    // --- disable() ---

    describe('disable()', function () {
        beforeEach(function () {
            // First enable the plugin so disable can proceed
            plugin.enable();
            execRecorder.flushSuccess();
        });

        test('ED-07: calls cordova.exec with correct service and action', function () {
            plugin.disable();

            // exec called twice: once for enable, once for disable
            var disableCall = execRecorder.getCallsFor('BackgroundMode', 'disable');
            expect(disableCall).toHaveLength(1);
            expect(disableCall[0].args).toEqual([]);
        });

        test('ED-08: success callback sets _isEnabled to false', function () {
            expect(plugin._isEnabled).toBe(true);

            plugin.disable();
            execRecorder.flushSuccess();

            expect(plugin._isEnabled).toBe(false);
        });

        test('ED-09: success callback fires the "disable" event', function () {
            var listener = jest.fn();
            plugin.on('disable', listener);

            plugin.disable();
            execRecorder.flushSuccess();

            expect(listener).toHaveBeenCalledTimes(1);
        });

        test('ED-10: returns early when already disabled', function () {
            plugin.disable();
            execRecorder.flushSuccess();
            expect(plugin._isEnabled).toBe(false);

            var countBefore = execRecorder.getCallCount();
            plugin.disable();
            // No new exec call
            expect(execRecorder.getCallCount()).toBe(countBefore);
        });

        test('ED-11: error callback is null [F2]', function () {
            plugin.disable();

            var disableCalls = execRecorder.getCallsFor('BackgroundMode', 'disable');
            expect(disableCalls[0].errorCb).toBeNull();
        });
    });

    // --- setEnabled() ---

    describe('setEnabled()', function () {
        test('ED-12: setEnabled(true) delegates to enable()', function () {
            plugin.setEnabled(true);

            var enableCalls = execRecorder.getCallsFor('BackgroundMode', 'enable');
            expect(enableCalls).toHaveLength(1);
        });

        test('ED-13: setEnabled(false) delegates to disable()', function () {
            // First enable
            plugin.enable();
            execRecorder.flushSuccess();

            plugin.setEnabled(false);

            var disableCalls = execRecorder.getCallsFor('BackgroundMode', 'disable');
            expect(disableCalls).toHaveLength(1);
        });
    });
});
