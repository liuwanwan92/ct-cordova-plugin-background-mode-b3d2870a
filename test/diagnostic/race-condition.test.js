/**
 * race-condition.test.js — Deterministic rapid toggle reproduction.
 *
 * Demonstrates that rapid enable/disable toggles produce callbacks
 * whose final state depends on flush order, not call order.
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('Race Condition — Rapid Toggle', function () {
    var mocks, plugin, execRecorder;

    beforeEach(function () {
        mocks = setupCordovaGlobals('browser');
        plugin = loadPluginModule(mocks, 'browser');
        execRecorder = mocks.execRecorder;
    });

    test('RC-01: enable then disable before enable callback fires — two pending', function () {
        // enable() proceeds because _isEnabled starts as false
        plugin.enable();
        expect(execRecorder.getUnresolvedCount()).toBe(1);

        // Simulate the callback having already set _isEnabled = true
        // (as if the exec resolved instantly, which it does in browser proxy)
        plugin._isEnabled = true;

        // Now disable() proceeds
        plugin.disable();
        expect(execRecorder.getUnresolvedCount()).toBe(2);
    });

    test('RC-02: flushing in call order (enable first) produces correct final state', function () {
        plugin.enable();
        plugin._isEnabled = true; // simulate immediate resolution
        plugin.disable();

        // Flush in order: enable callback (index 0), then disable callback (index 1)
        execRecorder.flushCall(0); // enable callback → _isEnabled = true
        expect(plugin._isEnabled).toBe(true);

        execRecorder.flushCall(1); // disable callback → _isEnabled = false
        expect(plugin._isEnabled).toBe(false); // correct final state
    });

    test('RC-03: flushing in REVERSE order produces INCORRECT final state', function () {
        plugin.enable();
        plugin._isEnabled = true;
        plugin.disable();

        // Flush in reverse: disable callback (index 1) first
        execRecorder.flushCall(1); // disable callback → _isEnabled = false
        expect(plugin._isEnabled).toBe(false);

        // Then enable callback (index 0)
        execRecorder.flushCall(0); // enable callback → _isEnabled = true
        expect(plugin._isEnabled).toBe(true);
        // WRONG! User's intent was to end up disabled, but state says enabled
    });

    test('RC-04: triple toggle (enable, disable, enable) — 3 pending callbacks', function () {
        plugin.enable();
        plugin._isEnabled = true;
        plugin.disable();
        plugin._isEnabled = false;
        plugin.enable();

        expect(execRecorder.getUnresolvedCount()).toBe(3);

        // Flush all in order
        execRecorder.flushSuccess();

        // Final state depends on last callback: enable → _isEnabled = true
        expect(plugin._isEnabled).toBe(true);
    });

    test('RC-05: events fire in callback-flush order, not call order', function () {
        var events = [];
        plugin.on('enable', function () { events.push('enable'); });
        plugin.on('disable', function () { events.push('disable'); });

        plugin.enable();
        plugin._isEnabled = true;
        plugin.disable();

        // Flush in reverse order
        execRecorder.flushCall(1); // disable callback fires first
        execRecorder.flushCall(0); // enable callback fires second

        // Events fired in flush order, not call order
        expect(events).toEqual(['disable', 'enable']);
    });

    test('RC-06: browser proxy (synchronous) eliminates race conditions', function () {
        // Load browser proxy
        var loadBrowserProxy = require('../helpers/module-factory').loadBrowserProxy;
        var proxy = loadBrowserProxy();

        var callOrder = [];

        // With the real browser proxy, success() is called synchronously
        var success1 = function () { callOrder.push('enable-done'); };
        proxy.enable(success1);

        var success2 = function () { callOrder.push('disable-done'); };
        proxy.disable(success2);

        // Both resolved synchronously, in call order
        expect(callOrder).toEqual(['enable-done', 'disable-done']);
    });
});
