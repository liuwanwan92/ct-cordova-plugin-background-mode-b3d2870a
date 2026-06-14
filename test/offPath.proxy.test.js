/*
 * OFF-path / local-preview safety: proves that with diagnostics never started,
 * the browser proxy behaves exactly as before (enable/disable synchronously call
 * success), and that nothing has wrapped cordova.exec or the event system. If
 * any of these break, local preview could silently break.
 */
const loadPlugin = require('./harness/loadPlugin');

describe('OFF-path / local-preview safety', () => {
    let h;
    beforeEach(() => { h = loadPlugin.fresh({ platform: 'browser' }); });

    test('proxy enable() calls success exactly once, synchronously; error unused', () => {
        const handler = h.commandProxy.get('BackgroundMode', 'enable');
        expect(typeof handler).toBe('function');

        const success = jest.fn();
        const error = jest.fn();
        handler(success, error, []);

        // success already called right after the synchronous handler returned
        expect(success).toHaveBeenCalledTimes(1);
        expect(error).not.toHaveBeenCalled();
    });

    test('proxy disable() calls success exactly once, synchronously; error unused', () => {
        const handler = h.commandProxy.get('BackgroundMode', 'disable');
        expect(typeof handler).toBe('function');

        const success = jest.fn();
        const error = jest.fn();
        handler(success, error, []);

        expect(success).toHaveBeenCalledTimes(1);
        expect(error).not.toHaveBeenCalled();
    });

    test('with diagnostics never started, cordova.exec and fireEvent are unwrapped', () => {
        expect(h.cordova.exec.__bgmDiag).toBeUndefined();
        expect(typeof h.api.fireEvent).toBe('function');
        expect(h.api.fireEvent.__bgmDiag).toBeUndefined();
    });

    test('exec("BackgroundMode","enable") drives success, never error', () => {
        const success = jest.fn();
        const error = jest.fn();
        h.cordova.exec(success, error, 'BackgroundMode', 'enable', []);
        expect(success).toHaveBeenCalledTimes(1);
        expect(error).not.toHaveBeenCalled();
    });
});
