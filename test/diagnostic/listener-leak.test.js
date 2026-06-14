/**
 * listener-leak.test.js — Listener growth measurement.
 *
 * Documents unbounded listener growth (F6): no automatic cleanup,
 * no once(), no removeAllListeners().
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('Listener Leak [F6]', function () {
    var plugin;

    beforeEach(function () {
        var mocks = setupCordovaGlobals('browser');
        plugin = loadPluginModule(mocks, 'browser');
    });

    test('LL-01: registering 100 listeners on same event — all stored', function () {
        for (var i = 0; i < 100; i++) {
            plugin.on('activate', jest.fn());
        }

        expect(plugin._listener['activate']).toHaveLength(100);
    });

    test('LL-02: duplicate registration creates separate entries', function () {
        var fn = jest.fn();
        plugin.on('activate', fn);
        plugin.on('activate', fn);

        expect(plugin._listener['activate']).toHaveLength(2);

        // Both entries fire independently
        plugin.fireEvent('activate');
        expect(fn).toHaveBeenCalledTimes(2);
    });

    test('LL-03: un() removes only first matching entry even with duplicates', function () {
        var fn = jest.fn();
        plugin.on('activate', fn);
        plugin.on('activate', fn);
        plugin.on('activate', fn);

        plugin.un('activate', fn);
        expect(plugin._listener['activate']).toHaveLength(2);

        plugin.un('activate', fn);
        expect(plugin._listener['activate']).toHaveLength(1);

        plugin.un('activate', fn);
        expect(plugin._listener['activate']).toHaveLength(0);
    });

    test('LL-04: listeners survive disable/enable cycle', function () {
        var listener = jest.fn();
        plugin.on('activate', listener);
        expect(plugin._listener['activate']).toHaveLength(1);

        // Simulate state transitions (without exec — just mutate state)
        plugin._isEnabled = true;
        plugin._isEnabled = false;

        // Listener still present — no cleanup on state transitions
        expect(plugin._listener['activate']).toHaveLength(1);
    });

    test('LL-05: 1000 listeners consume measurable memory', function () {
        var before = Object.keys(plugin._listener).length;
        expect(before).toBe(0);

        for (var i = 0; i < 1000; i++) {
            plugin.on('event-' + (i % 10), jest.fn());
        }

        // 10 different event names, each with 100 listeners
        var eventNames = Object.keys(plugin._listener);
        expect(eventNames).toHaveLength(10);

        var totalListeners = 0;
        for (var j = 0; j < eventNames.length; j++) {
            totalListeners += plugin._listener[eventNames[j]].length;
        }
        expect(totalListeners).toBe(1000);
    });

    test('LL-06: firing event with 100 listeners calls all 100', function () {
        var listeners = [];
        for (var i = 0; i < 100; i++) {
            var fn = jest.fn();
            listeners.push(fn);
            plugin.on('activate', fn);
        }

        plugin.fireEvent('activate');

        for (var j = 0; j < listeners.length; j++) {
            expect(listeners[j]).toHaveBeenCalledTimes(1);
        }
    });

    test('LL-07: removing listener during iteration is safe', function () {
        var callCount = 0;
        var fn1 = jest.fn(function () {
            callCount++;
            // Remove fn2 while fn1 is firing
            plugin.un('activate', fn2);
        });
        var fn2 = jest.fn(function () {
            callCount++;
        });

        plugin.on('activate', fn1);
        plugin.on('activate', fn2);

        plugin.fireEvent('activate');

        // fn1 was called and removed fn2 before fn2 could fire
        expect(fn1).toHaveBeenCalledTimes(1);
        expect(fn2).not.toHaveBeenCalled();
        expect(callCount).toBe(1);
    });
});
