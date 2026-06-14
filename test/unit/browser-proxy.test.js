/**
 * browser-proxy.test.js — Tests for src/browser/BackgroundModeProxy.js
 *
 * Verifies proxy registration, enable/disable behavior, and
 * documents convention deviations (F7, F8).
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadBrowserProxy = require('../helpers/module-factory').loadBrowserProxy;

describe('Browser Proxy (BackgroundModeProxy)', function () {
    var mocks, proxy;

    beforeEach(function () {
        mocks = setupCordovaGlobals('browser');
        proxy = loadBrowserProxy();
    });

    test('BP-01: registers via commandProxy.add with correct service name', function () {
        expect(mocks.commandProxy.add).toHaveBeenCalledWith(
            'BackgroundMode',
            expect.any(Object)
        );
    });

    test('BP-02: enable() calls success callback synchronously', function () {
        var success = jest.fn();
        var error = jest.fn();
        proxy.enable(success, error);

        expect(success).toHaveBeenCalledTimes(1);
        expect(success).toHaveBeenCalledWith();
    });

    test('BP-03: disable() calls success callback synchronously', function () {
        var success = jest.fn();
        var error = jest.fn();
        proxy.disable(success, error);

        expect(success).toHaveBeenCalledTimes(1);
        expect(success).toHaveBeenCalledWith();
    });

    test('BP-04: enable() never calls the error callback', function () {
        var success = jest.fn();
        var error = jest.fn();
        proxy.enable(success, error);

        expect(error).not.toHaveBeenCalled();
    });

    test('BP-05: disable() never calls the error callback', function () {
        var success = jest.fn();
        var error = jest.fn();
        proxy.disable(success, error);

        expect(error).not.toHaveBeenCalled();
    });

    test('BP-06: proxy has no configure method [F7]', function () {
        expect(proxy.configure).toBeUndefined();
    });

    test('BP-07: proxy has no activate/deactivate mechanism [F8]', function () {
        // The proxy only exports enable and disable — no lifecycle hooks
        var ownKeys = Object.keys(proxy);
        expect(ownKeys).toEqual(['enable', 'disable']);
    });

    test('BP-08: enable/disable ignore extra arguments gracefully', function () {
        var success = jest.fn();
        // Pass extra arguments — should not throw
        expect(function () {
            proxy.enable(success, null, 'extra', 42);
            proxy.disable(success, null, 'extra', 42);
        }).not.toThrow();
        expect(success).toHaveBeenCalledTimes(2);
    });
});
