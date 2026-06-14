/*
 * Contract / regression: assert the proxy registration against the shared
 * contract spec. Green today; alarms if the registered surface or the latent
 * gaps ever change without updating BackgroundModeContract.
 */
const loadPlugin = require('./harness/loadPlugin');
const CONTRACT = require('../src/browser/BackgroundModeContract');

describe('contract: registration matches the spec (regression alarm)', () => {
    let h;
    beforeEach(() => { h = loadPlugin.fresh({ platform: 'browser' }); });

    test('proxy registers exactly the contract registeredServices for BackgroundMode', () => {
        const registered = h.commandProxy._registry.BackgroundMode;
        expect(registered).toBeDefined();

        const actions = Object.keys(registered)
            .filter((k) => typeof registered[k] === 'function')
            .sort();
        expect(actions).toEqual(CONTRACT.registeredServices.BackgroundMode.slice().sort());
    });

    test('every BackgroundModeExt action is unhandled (unknown service -> null)', () => {
        CONTRACT.execTargets.BackgroundModeExt.forEach((action) => {
            expect(h.commandProxy.get('BackgroundModeExt', action)).toBeNull();
        });
    });

    test('BackgroundMode.configure is unhandled (known service / unknown action -> undefined)', () => {
        expect(h.commandProxy.get('BackgroundMode', 'configure')).toBeUndefined();
    });

    test('contract documents deactivate and failure events (currently unemittable on browser)', () => {
        expect(CONTRACT.events).toEqual(expect.arrayContaining(['deactivate', 'failure']));
    });
});
