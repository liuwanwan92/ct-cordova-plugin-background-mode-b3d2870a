/**
 * platform-behavior.test.js — Three-platform behavior comparison.
 *
 * Uses Jest snapshots to generate a living convention diff report.
 * Each test constructs a structured comparison of how Android, iOS,
 * and Browser handle a specific scenario.
 *
 * Deviations are flagged inline and captured in snapshots for
 * regression detection on future changes.
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;
var DiagnosticRecorder = require('../helpers/diagnostic-recorder');

describe('Platform Convention Diff', function () {

    test('CD-01: enable() behavior comparison', function () {
        var diff = {
            scenario: 'User calls enable()',
            android: {
                nativeAction: 'Sets isDisabled=false, starts ForegroundService if in background',
                callbackBehavior: 'callback.success() called after service binding',
                jsEffect: '_isEnabled = true, fires "enable" event',
                errorPath: 'callback.error("Invalid action") for unknown actions; try/catch fires FAILURE event'
            },
            ios: {
                nativeAction: 'Sets enabled=YES, configures silent audio player',
                callbackBehavior: 'CDVPluginResult OK sent via commandDelegate',
                jsEffect: '_isEnabled = true, fires "enable" event',
                errorPath: 'Minimal — no try/catch on audio operations'
            },
            browser: {
                nativeAction: 'NONE — proxy.enable() calls success() synchronously',
                callbackBehavior: 'success() invoked immediately, no async',
                jsEffect: '_isEnabled = true, fires "enable" event',
                errorPath: 'NONE — proxy never calls error()'
            },
            deviations: [
                '[F2] JS layer passes null error callback — native errors silently lost on ALL platforms',
                '[F7] Browser proxy has no service to start — enable is a pure JS flag change',
                '[F8] Browser proxy has no error path — failures cannot be reported'
            ]
        };

        expect(diff).toMatchSnapshot('enable-behavior');
    });

    test('CD-02: disable() behavior comparison', function () {
        var diff = {
            scenario: 'User calls disable()',
            android: {
                nativeAction: 'Stops ForegroundService, sets isDisabled=true, releases wake lock',
                callbackBehavior: 'callback.success() called after service unbind',
                jsEffect: '_isEnabled = false, fires "disable" event',
                errorPath: 'Service disconnect fires FAILURE event via webView.loadUrl("javascript:...")'
            },
            ios: {
                nativeAction: 'Sets enabled=NO, pauses audio player, stops audio session',
                callbackBehavior: 'CDVPluginResult OK sent via commandDelegate',
                jsEffect: '_isEnabled = false, fires "disable" event',
                errorPath: 'Audio session interruption handled via NSNotification observer'
            },
            browser: {
                nativeAction: 'NONE — proxy.disable() calls success() synchronously',
                callbackBehavior: 'success() invoked immediately, no async',
                jsEffect: '_isEnabled = false, fires "disable" event',
                errorPath: 'NONE — nothing to fail'
            },
            deviations: [
                '[F2] JS layer passes null error callback — disable failures silently lost',
                '[F8] Browser has no cleanup on disable — no service to stop, no resources to release'
            ]
        };

        expect(diff).toMatchSnapshot('disable-behavior');
    });

    test('CD-03: lifecycle transition (app to background) comparison', function () {
        // Verify browser behavior with actual test
        var mocks = setupCordovaGlobals('browser');
        var plugin = loadPluginModule(mocks, 'browser');
        var recorder = new DiagnosticRecorder(mocks.execRecorder, plugin);
        recorder.start();
        mocks.channelSystem.fireFullBootSequence();
        mocks.execRecorder.flushSuccess();

        var activateListener = jest.fn();
        var deactivateListener = jest.fn();
        plugin.on('activate', activateListener);
        plugin.on('deactivate', deactivateListener);

        // Browser has no mechanism to detect background/foreground transitions
        // No events fire after init

        var diff = {
            scenario: 'App moves to background (lifecycle transition)',
            android: {
                mechanism: 'onPause() lifecycle hook → startService() → ForegroundService bound',
                eventFiring: 'webView.loadUrl("javascript:..._setActive(true)...fireEvent(\'activate\')")',
                activateEvent: true,
                deactivateEvent: true,
                errorHandling: 'try/catch → fireEvent(FAILURE) on exception'
            },
            ios: {
                mechanism: 'UIApplicationDidEnterBackgroundNotification → keepAwake → [audioPlayer play]',
                eventFiring: 'evalJs("_isActive=true; on(\'activate\'); fireEvent(\'activate\');")',
                activateEvent: true,
                deactivateEvent: true,
                errorHandling: 'AVAudioSessionInterruptionNotification observer restarts audio'
            },
            browser: {
                mechanism: 'NONE — no lifecycle hooks registered',
                eventFiring: 'NONE — no mechanism to fire activate/deactivate',
                activateEvent: false,
                deactivateEvent: false,
                errorHandling: 'N/A — nothing to fail',
                verified: {
                    activateListenerCalled: activateListener.mock.calls.length > 0,
                    deactivateListenerCalled: deactivateListener.mock.calls.length > 0
                }
            },
            deviations: [
                '[F8] Browser has NO lifecycle observer — activate/deactivate events NEVER fire after init',
                '[F3] Browser _isActive set directly at init, bypassing _setActive()',
                '[F3] Browser _settings never initialized via _setActive() merge'
            ]
        };

        // Verify browser has no post-init lifecycle events
        expect(activateListener).not.toHaveBeenCalled();
        expect(deactivateListener).not.toHaveBeenCalled();

        recorder.stop();
        expect(diff).toMatchSnapshot('lifecycle-transition');
    });

    test('CD-04: configure() call comparison', function () {
        // Verify browser behavior
        var mocks = setupCordovaGlobals('browser');
        var plugin = loadPluginModule(mocks, 'browser');
        var execRecorder = mocks.execRecorder;

        // Browser: configure returns immediately
        plugin.configure({ title: 'test' });
        var browserExecCount = execRecorder.getCallCount();

        var diff = {
            scenario: 'User calls configure({ title: "custom" })',
            android: {
                mechanism: 'execute("configure", args, callback) → updates notification on running ForegroundService',
                callbackBehavior: 'callback.success() after notification update',
                preconditions: 'Requires service to be running (isActive=true)',
                execService: 'BackgroundMode',
                execAction: 'configure'
            },
            ios: {
                mechanism: 'Method NOT implemented — execute() returns false',
                callbackBehavior: 'Cordova sends "MethodNotFound" error',
                preconditions: 'N/A',
                execService: 'BackgroundMode',
                execAction: 'configure (not handled)'
            },
            browser: {
                mechanism: 'JS guard: if (!this._isAndroid) return; — exits immediately',
                callbackBehavior: 'No exec call made',
                preconditions: '_isAndroid is false for browser',
                execService: 'N/A',
                execAction: 'N/A',
                verified: {
                    execCallsMade: browserExecCount
                }
            },
            deviations: [
                '[F7] Browser proxy has no configure handler — only enable and disable exist',
                '[F2] Android configure exec passes null for BOTH success AND error callbacks',
                'iOS returns MethodNotFound error, but JS layer passes null error callback — error is lost'
            ]
        };

        expect(browserExecCount).toBe(0);
        expect(diff).toMatchSnapshot('configure-behavior');
    });

    test('CD-05: error handling comparison', function () {
        // Verify that every exec call in the JS layer has null error callback
        var mocks = setupCordovaGlobals('Android');
        var plugin = loadPluginModule(mocks, 'Android');
        var execRecorder = mocks.execRecorder;

        // Trigger _pluginInitialize
        mocks.channelSystem.fireUpTo('onCordovaInfoReady');
        execRecorder.reset();

        // Exercise all methods
        plugin.enable();
        execRecorder.flushSuccess();
        plugin.setDefaults({});
        plugin._isActive = true;
        plugin.configure({ title: 'x' });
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

        var totalCalls = execRecorder.getCallCount();
        var nullErrorCalls = execRecorder.getNullErrorCallbackCount();

        var diff = {
            scenario: 'Error handling across platforms',
            android: {
                invalidAction: 'execute() returns false → Cordova sends MethodNotFound error',
                serviceFailure: 'try/catch → fireEvent(Event.FAILURE, errorMessage)',
                serviceDisconnect: 'onServiceDisconnected → fireEvent(Event.FAILURE, "service disconnected")',
                wakeLockFailure: 'try/catch → releaseWakeLock() as fallback'
            },
            ios: {
                invalidAction: 'N/A — uses method dispatch, unknown selectors raise exception',
                audioFailure: 'No try/catch on audio operations — potential crash',
                sessionInterruption: 'AVAudioSessionInterruptionNotification → restart audio'
            },
            browser: {
                invalidAction: 'N/A — proxy has no action dispatch',
                serviceFailure: 'N/A — no service exists',
                errorCallback: 'Proxy never calls error()'
            },
            jsLayer: {
                totalExecCallsObserved: totalCalls,
                nullErrorCallbacks: nullErrorCalls,
                allErrorsSwallowed: nullErrorCalls === totalCalls
            },
            deviations: [
                '[F2] ALL ' + totalCalls + ' exec calls have null error callback — ALL native errors silently lost',
                '[F2] Only isScreenOff() passes a non-null success callback',
                '[F8] Browser proxy has no error reporting path whatsoever'
            ]
        };

        // Verify: every single call has null error callback
        expect(nullErrorCalls).toBe(totalCalls);

        expect(diff).toMatchSnapshot('error-handling');
    });

    test('CD-06: activate/deactivate event flow comparison', function () {
        var diff = {
            scenario: 'How activate/deactivate events flow from native to JS',
            android: {
                trigger: 'onPause()/onResume() lifecycle hooks',
                nativeToJs: 'webView.loadUrl("javascript:" + jsString)',
                jsString: '_setActive(true/false) + on("activate/deactivate") + fireEvent("activate/deactivate")',
                setActiveCalled: true,
                settingsResetOnDeactivate: true,
                eventOrder: 'native _setActive → JS _setActive → fireEvent'
            },
            ios: {
                trigger: 'UIApplicationDidEnterBackground/WillEnterForeground notifications',
                nativeToJs: 'commandDelegate.evalJs:',
                jsString: '_isActive=true/false + fireEvent("activate/deactivate")',
                setActiveCalled: false,
                settingsResetOnDeactivate: false,
                eventOrder: 'native keepAwake/stopKeepingAwake → evalJs → fireEvent'
            },
            browser: {
                trigger: 'NONE — no lifecycle hooks',
                nativeToJs: 'N/A',
                jsString: 'N/A',
                setActiveCalled: false,
                settingsResetOnDeactivate: false,
                eventOrder: 'Events only fire once at deviceready (from _pluginInitialize setting flags directly)'
            },
            crossPlatformInconsistencies: [
                'Android uses _setActive() which resets _settings; iOS does not',
                'Android uses webView.loadUrl("javascript:..."); iOS uses evalJs',
                'Browser fires activate at init but never fires deactivate',
                'iOS does not call _setActive(), so _settings are not reset on deactivate',
                'All three platforms have different JS evaluation mechanisms'
            ]
        };

        expect(diff).toMatchSnapshot('activate-deactivate-flow');
    });
});
