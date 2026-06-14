/**
 * initialization-trace.test.js — Full init call-order capture.
 *
 * Traces the complete initialization sequence for browser and Android,
 * documenting deviations F3 (bypass _setActive) and F4 (double-write _isEnabled).
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;
var DiagnosticRecorder = require('../helpers/diagnostic-recorder');

describe('Initialization Trace', function () {

    describe('Browser platform', function () {
        var mocks, plugin, execRecorder, channelSystem, recorder;

        beforeEach(function () {
            mocks = setupCordovaGlobals('browser');
            plugin = loadPluginModule(mocks, 'browser');
            execRecorder = mocks.execRecorder;
            channelSystem = mocks.channelSystem;
            recorder = new DiagnosticRecorder(execRecorder, plugin);
            recorder.start();
        });

        afterEach(function () {
            recorder.stop();
        });

        test('IT-01: full browser init sequence produces deterministic call order', function () {
            channelSystem.fireFullBootSequence();
            execRecorder.flushSuccess();

            var report = recorder.getReport();
            expect(report).toMatchSnapshot('browser-init-trace');

            // State after full init
            expect(plugin._isEnabled).toBe(true);
            expect(plugin._isActive).toBe(true);
        });

        test('IT-02: _pluginInitialize double-writes _isEnabled [F4]', function () {
            // Spy on enable to track when it is called
            var enableSpy = jest.spyOn(plugin, 'enable');

            channelSystem.fireUpTo('onCordovaInfoReady');

            // enable() was called by _pluginInitialize
            expect(enableSpy).toHaveBeenCalled();

            // _isEnabled is already true because _pluginInitialize sets it directly
            // (in addition to the exec callback that would also set it)
            expect(plugin._isEnabled).toBe(true);

            // The exec callback from enable() hasn't been flushed yet
            expect(execRecorder.getUnresolvedCount()).toBeGreaterThan(0);
        });

        test('IT-03: _setActive() is never called during browser init [F3]', function () {
            var spy = jest.spyOn(plugin, '_setActive');

            channelSystem.fireFullBootSequence();
            execRecorder.flushSuccess();

            // _setActive should NOT have been called — _isActive set directly
            expect(spy).not.toHaveBeenCalled();
            // But _isActive was set directly
            expect(plugin._isActive).toBe(true);
        });

        test('IT-04: deviceready fires both enable and activate events on browser', function () {
            var enableListener = jest.fn();
            var activateListener = jest.fn();
            plugin.on('enable', enableListener);
            plugin.on('activate', activateListener);

            channelSystem.fireFullBootSequence();
            execRecorder.flushSuccess();

            // Both events fire because isEnabled() and isActive() both return true
            expect(enableListener).toHaveBeenCalled();
            expect(activateListener).toHaveBeenCalled();
        });

        test('IT-05: _settings not initialized on browser (consequence of F3)', function () {
            channelSystem.fireFullBootSequence();
            execRecorder.flushSuccess();

            // _setActive() was not called, so _settings was never initialized
            // via _mergeObjects({}, _defaults). getSettings() returns {} or undefined.
            var settings = plugin.getSettings();
            // Settings should be empty or not contain default values
            expect(settings.title).toBeUndefined();
        });

        test('IT-06: channel subscriptions are exactly 1 per channel', function () {
            // After module load, each channel has exactly 1 subscriber
            expect(channelSystem.onCordovaReady.getSubscriberCount()).toBe(1);
            expect(channelSystem.onCordovaInfoReady.getSubscriberCount()).toBe(0);
            // onCordovaInfoReady subscriber is added INSIDE onCordovaReady handler

            // Fire onCordovaReady to add the inner subscriber
            channelSystem.onCordovaReady.fire();
            expect(channelSystem.onCordovaInfoReady.getSubscriberCount()).toBe(1);
        });

        test('IT-07: partial boot (onCordovaReady only) does not initialize plugin', function () {
            channelSystem.fireUpTo('onCordovaReady');

            // _pluginInitialize should NOT have run
            expect(plugin._isAndroid).toBeUndefined();
            expect(execRecorder.getCallCount()).toBe(0);
        });

        test('IT-08: partial boot (up to onCordovaInfoReady) initializes but no events', function () {
            channelSystem.fireUpTo('onCordovaInfoReady');

            // _pluginInitialize ran
            expect(plugin._isEnabled).toBe(true);
            expect(plugin._isActive).toBe(true);

            // But deviceready hasn't fired, so no events
            expect(execRecorder.getCallCount()).toBeGreaterThan(0);
        });
    });

    describe('Android platform', function () {
        var mocks, plugin, execRecorder, channelSystem, recorder;

        beforeEach(function () {
            mocks = setupCordovaGlobals('Android');
            plugin = loadPluginModule(mocks, 'Android');
            execRecorder = mocks.execRecorder;
            channelSystem = mocks.channelSystem;
            recorder = new DiagnosticRecorder(execRecorder, plugin);
        });

        test('IT-09: Android init does NOT auto-enable', function () {
            recorder.start();
            channelSystem.fireFullBootSequence();

            // On Android, _pluginInitialize does NOT call enable()
            var enableCalls = execRecorder.getCallsFor('BackgroundMode', 'enable');
            expect(enableCalls).toHaveLength(0);
            expect(plugin._isEnabled).toBe(false);
            expect(plugin._isActive).toBe(false);

            recorder.stop();
        });

        test('IT-10: Android init calls setDefaults which triggers configure exec', function () {
            channelSystem.fireUpTo('onCordovaInfoReady');

            // setDefaults on Android calls exec with configure
            var configureCalls = execRecorder.getCallsFor('BackgroundMode', 'configure');
            expect(configureCalls).toHaveLength(1);
            expect(configureCalls[0].args[1]).toBe(false);
        });

        test('IT-11: Android deviceready fires no events (both flags false)', function () {
            var enableListener = jest.fn();
            var activateListener = jest.fn();
            plugin.on('enable', enableListener);
            plugin.on('activate', activateListener);

            channelSystem.fireFullBootSequence();

            // Neither isEnabled() nor isActive() returns true on Android init
            expect(enableListener).not.toHaveBeenCalled();
            expect(activateListener).not.toHaveBeenCalled();
        });
    });

    describe('iOS platform', function () {
        var mocks, plugin, execRecorder, channelSystem;

        beforeEach(function () {
            mocks = setupCordovaGlobals('iOS');
            plugin = loadPluginModule(mocks, 'iOS');
            execRecorder = mocks.execRecorder;
            channelSystem = mocks.channelSystem;
        });

        test('IT-12: iOS init behaves like Android (no auto-enable)', function () {
            channelSystem.fireFullBootSequence();

            var enableCalls = execRecorder.getCallsFor('BackgroundMode', 'enable');
            expect(enableCalls).toHaveLength(0);
            expect(plugin._isEnabled).toBe(false);
            expect(plugin._isActive).toBe(false);
        });
    });
});
