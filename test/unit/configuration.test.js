/**
 * configuration.test.js — Tests for getDefaults, setDefaults, configure.
 *
 * Documents that configure() exec call has null for both callbacks (F2).
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('Configuration (getDefaults/setDefaults/configure)', function () {
    var mocks, plugin, execRecorder;

    beforeEach(function () {
        mocks = setupCordovaGlobals('browser');
        plugin = loadPluginModule(mocks, 'browser');
        execRecorder = mocks.execRecorder;
    });

    // --- getDefaults() ---

    describe('getDefaults()', function () {
        test('CF-01: returns the default settings object', function () {
            var defaults = plugin.getDefaults();
            expect(defaults).toEqual({
                title: 'App is running in background',
                text: 'Doing heavy tasks.',
                bigText: false,
                resume: true,
                silent: false,
                hidden: true,
                color: undefined,
                icon: 'icon'
            });
        });

        test('CF-02: returns a reference to the same object', function () {
            var d1 = plugin.getDefaults();
            var d2 = plugin.getDefaults();
            expect(d1).toBe(d2);
        });
    });

    // --- setDefaults() ---

    describe('setDefaults()', function () {
        test('CF-03: merges overrides into defaults', function () {
            plugin.setDefaults({ title: 'Custom title' });
            expect(plugin.getDefaults().title).toBe('Custom title');
            // Other defaults unchanged
            expect(plugin.getDefaults().text).toBe('Doing heavy tasks.');
        });

        test('CF-04: ignores keys not in defaults', function () {
            plugin.setDefaults({ unknownKey: 'value' });
            expect(plugin.getDefaults().unknownKey).toBeUndefined();
        });

        test('CF-05: does NOT call exec on non-Android platform', function () {
            // Platform is 'browser', _isAndroid is undefined (falsy)
            plugin.setDefaults({ title: 'New' });
            expect(execRecorder.getCallCount()).toBe(0);
        });

        test('CF-06: calls exec with configure on Android', function () {
            // Simulate Android flag
            plugin._isAndroid = true;

            plugin.setDefaults({ title: 'Android title' });

            var configureCalls = execRecorder.getCallsFor('BackgroundMode', 'configure');
            expect(configureCalls).toHaveLength(1);
            expect(configureCalls[0].args[1]).toBe(false);
        });

        test('CF-07: Android configure exec has null for both callbacks [F2]', function () {
            plugin._isAndroid = true;
            plugin.setDefaults({});

            var call = execRecorder.calls[0];
            expect(call.successCb).toBeNull();
            expect(call.errorCb).toBeNull();
        });
    });

    // --- configure() ---

    describe('configure()', function () {
        test('CF-08: returns immediately on non-Android', function () {
            plugin.configure({ title: 'test' });
            expect(execRecorder.getCallCount()).toBe(0);
        });

        test('CF-09: returns immediately when not active on Android', function () {
            plugin._isAndroid = true;
            plugin._isActive = false;

            var consoleSpy = jest.spyOn(console, 'log').mockImplementation();
            plugin.configure({ title: 'test' });
            consoleSpy.mockRestore();

            expect(execRecorder.getCallCount()).toBe(0);
        });

        test('CF-10: calls exec when active on Android', function () {
            plugin._isAndroid = true;
            plugin._isActive = true;

            plugin.configure({ title: 'Custom' });

            var calls = execRecorder.getCallsFor('BackgroundMode', 'configure');
            expect(calls).toHaveLength(1);
            expect(calls[0].args[1]).toBe(true);
        });

        test('CF-11: configure exec has null for BOTH callbacks [F2]', function () {
            plugin._isAndroid = true;
            plugin._isActive = true;

            plugin.configure({ title: 'test' });

            var call = execRecorder.getCallsFor('BackgroundMode', 'configure')[0];
            expect(call.successCb).toBeNull();
            expect(call.errorCb).toBeNull();
        });

        test('CF-12: merges options with settings and defaults', function () {
            plugin._isAndroid = true;
            plugin._isActive = true;

            plugin.configure({ title: 'Merged' });

            expect(plugin._settings.title).toBe('Merged');
            // Defaults filled in for missing keys
            expect(plugin._settings.text).toBe('Doing heavy tasks.');
        });
    });

    // --- getSettings() ---

    describe('getSettings()', function () {
        test('CF-13: returns empty object when _settings not initialized', function () {
            expect(plugin.getSettings()).toEqual({});
        });

        test('CF-14: returns _settings after configure()', function () {
            plugin._isAndroid = true;
            plugin._isActive = true;
            plugin.configure({ title: 'Active' });

            expect(plugin.getSettings().title).toBe('Active');
        });
    });

    // --- _mergeObjects() ---

    describe('_mergeObjects()', function () {
        test('CF-15: adds keys from source that are missing in target', function () {
            var target = { a: 1 };
            var source = { b: 2, c: 3 };
            var result = plugin._mergeObjects(target, source);

            expect(result).toEqual({ a: 1, b: 2, c: 3 });
        });

        test('CF-16: does NOT overwrite existing keys in target', function () {
            var target = { a: 1, b: 'original' };
            var source = { b: 'override', c: 3 };
            var result = plugin._mergeObjects(target, source);

            expect(result.b).toBe('original');
        });
    });
});
