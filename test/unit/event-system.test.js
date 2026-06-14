/**
 * event-system.test.js — Tests for the custom event emitter (on/un/fireEvent).
 *
 * Documents listener leak (F6): no once(), no removeAllListeners(),
 * no automatic cleanup.
 */

var setupCordovaGlobals = require('../mocks/cordova-globals').setupCordovaGlobals;
var loadPluginModule = require('../helpers/module-factory').loadPluginModule;

describe('Event System (on/un/fireEvent)', function () {
    var plugin;

    beforeEach(function () {
        var mocks = setupCordovaGlobals('browser');
        plugin = loadPluginModule(mocks, 'browser');
    });

    // --- on() ---

    describe('on()', function () {
        test('EV-01: registers listener in _listener[event]', function () {
            var fn = jest.fn();
            plugin.on('activate', fn);

            expect(plugin._listener['activate']).toHaveLength(1);
            expect(plugin._listener['activate'][0][0]).toBe(fn);
        });

        test('EV-02: ignores non-function argument', function () {
            plugin.on('activate', 'not a function');
            plugin.on('activate', null);
            plugin.on('activate', 42);

            expect(plugin._listener['activate']).toBeUndefined();
        });

        test('EV-03: stores custom scope correctly', function () {
            var fn = jest.fn();
            var scope = { custom: true };
            plugin.on('activate', fn, scope);

            expect(plugin._listener['activate'][0][1]).toBe(scope);
        });

        test('EV-04: defaults scope to window when not provided', function () {
            var fn = jest.fn();
            plugin.on('activate', fn);

            expect(plugin._listener['activate'][0][1]).toBe(global.window);
        });

        test('EV-05: creates listener array for new events', function () {
            var fn = jest.fn();
            plugin.on('custom-event', fn);

            expect(plugin._listener['custom-event']).toBeDefined();
            expect(Array.isArray(plugin._listener['custom-event'])).toBe(true);
        });
    });

    // --- fireEvent() ---

    describe('fireEvent()', function () {
        test('EV-06: invokes all registered listeners', function () {
            var fn1 = jest.fn();
            var fn2 = jest.fn();
            plugin.on('activate', fn1);
            plugin.on('activate', fn2);

            plugin.fireEvent('activate');

            expect(fn1).toHaveBeenCalledTimes(1);
            expect(fn2).toHaveBeenCalledTimes(1);
        });

        test('EV-07: passes extra arguments to listeners', function () {
            var fn = jest.fn();
            plugin.on('activate', fn);

            plugin.fireEvent('activate', 'extra', 42);

            expect(fn).toHaveBeenCalledWith('extra', 42);
        });

        test('EV-08: is a safe no-op when no listeners registered', function () {
            expect(function () {
                plugin.fireEvent('nonexistent-event');
            }).not.toThrow();
        });

        test('EV-09: calls listeners with correct scope', function () {
            var scope = { id: 'test-scope' };
            var fn = jest.fn(function () {
                expect(this).toBe(scope);
            });
            plugin.on('activate', fn, scope);

            plugin.fireEvent('activate');
            expect(fn).toHaveBeenCalledTimes(1);
        });
    });

    // --- un() ---

    describe('un()', function () {
        test('EV-10: removes specific listener by reference', function () {
            var fn = jest.fn();
            plugin.on('activate', fn);
            expect(plugin._listener['activate']).toHaveLength(1);

            plugin.un('activate', fn);
            expect(plugin._listener['activate']).toHaveLength(0);
        });

        test('EV-11: does nothing when callback reference does not match', function () {
            var fn1 = jest.fn();
            var fn2 = jest.fn();
            plugin.on('activate', fn1);

            plugin.un('activate', fn2);
            expect(plugin._listener['activate']).toHaveLength(1);
        });

        test('EV-12: is safe on nonexistent event', function () {
            expect(function () {
                plugin.un('nonexistent', jest.fn());
            }).not.toThrow();
        });

        test('EV-13: removes only first matching entry (not duplicates) [F6]', function () {
            var fn = jest.fn();
            plugin.on('activate', fn);
            plugin.on('activate', fn);
            expect(plugin._listener['activate']).toHaveLength(2);

            plugin.un('activate', fn);
            // Only one removed, one remains
            expect(plugin._listener['activate']).toHaveLength(1);
        });
    });

    // --- Listener leak documentation (F6) ---

    describe('Listener leak [F6]', function () {
        test('EV-14: registering same function twice creates two entries', function () {
            var fn = jest.fn();
            plugin.on('activate', fn);
            plugin.on('activate', fn);

            expect(plugin._listener['activate']).toHaveLength(2);

            // Both entries fire
            plugin.fireEvent('activate');
            expect(fn).toHaveBeenCalledTimes(2);
        });

        test('EV-15: no once() method exists', function () {
            expect(typeof plugin.once).toBe('undefined');
        });

        test('EV-16: no removeAllListeners() method exists', function () {
            expect(typeof plugin.removeAllListeners).toBe('undefined');
        });

        test('EV-17: no off() alias exists', function () {
            expect(typeof plugin.off).toBe('undefined');
        });

        test('EV-18: _listener starts empty', function () {
            expect(Object.keys(plugin._listener)).toHaveLength(0);
        });
    });
});
