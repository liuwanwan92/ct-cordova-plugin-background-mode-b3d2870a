/*
 * Characterization of how failures surface on the browser platform. www gates
 * BackgroundModeExt.* and BackgroundMode.configure behind `_isAndroid`, so they
 * don't fire in normal browser flow; we exec them directly to characterize the
 * latent contract gap. Assertions key off platform-true invariants ("success not
 * called"; registry null/undefined) rather than any exact upstream message.
 */
const loadPlugin = require('./harness/loadPlugin');

describe('characterization: failure surfaces on browser', () => {
    let h;
    beforeEach(() => { h = loadPlugin.fresh({ platform: 'browser' }); });

    test('unregistered service BackgroundModeExt.battery: success not called', () => {
        const success = jest.fn();
        const error = jest.fn();
        h.cordova.exec(success, error, 'BackgroundModeExt', 'battery', []);

        expect(success).not.toHaveBeenCalled();
        expect(error).toHaveBeenCalledTimes(1); // modeled cordova-browser missing-proxy
        expect(h.commandProxy.get('BackgroundModeExt', 'battery')).toBeNull(); // unknown service -> null
    });

    test('known service / unknown action BackgroundMode.configure: success not called', () => {
        const success = jest.fn();
        const error = jest.fn();
        h.cordova.exec(success, error, 'BackgroundMode', 'configure', [{}]);

        expect(success).not.toHaveBeenCalled();
        expect(error).toHaveBeenCalledTimes(1);
        expect(h.commandProxy.get('BackgroundMode', 'configure')).toBeUndefined(); // unknown action -> undefined
    });

    test('registered enable: exactly one success, zero error (no failure pathway)', () => {
        const success = jest.fn();
        const error = jest.fn();
        h.cordova.exec(success, error, 'BackgroundMode', 'enable', []);

        expect(success).toHaveBeenCalledTimes(1);
        expect(error).not.toHaveBeenCalled();
    });
});
