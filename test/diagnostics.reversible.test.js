/*
 * Reversibility: the diagnostic must leave no residue of its own. start() wraps
 * cordova.exec + fireEvent; stop() restores the EXACT originals. This guards the
 * OFF-path guarantee even after diagnostics has been used.
 */
const loadPlugin = require('./harness/loadPlugin');

describe('diagnostics: reversibility (no self-residue)', () => {
    let h, diag;
    beforeEach(() => {
        h = loadPlugin.fresh({ platform: 'browser' });
        diag = require('../src/browser/BackgroundModeDiagnostics');
    });
    afterEach(() => { if (diag.isRunning()) diag.stop(); });

    test('start wraps and stop restores exact originals', () => {
        const exec0 = h.cordova.exec;
        const fire0 = h.api.fireEvent;

        diag.start();
        expect(h.cordova.exec).not.toBe(exec0);
        expect(h.cordova.exec.__bgmDiag).toBe(true);
        expect(h.api.fireEvent).not.toBe(fire0);
        expect(h.api.fireEvent.__bgmDiag).toBe(true);

        diag.stop();
        expect(h.cordova.exec).toBe(exec0);
        expect(h.api.fireEvent).toBe(fire0);
        expect(h.cordova.exec.__bgmDiag).toBeUndefined();
        expect(h.api.fireEvent.__bgmDiag).toBeUndefined();
    });

    test('start is idempotent and start/stop/start stays clean', () => {
        diag.start();
        const wrapped = h.cordova.exec;
        diag.start(); // idempotent: must not double-wrap
        expect(h.cordova.exec).toBe(wrapped);

        diag.stop();
        diag.start();
        expect(diag.isRunning()).toBe(true);
        diag.stop();
        expect(diag.isRunning()).toBe(false);
    });

    test('reset clears the recorder while running', () => {
        diag.start();
        h.bootToDeviceReady();
        expect(diag.report().observed.events.length).toBeGreaterThan(0);

        diag.reset();
        expect(diag.report().observed.events.length).toBe(0);
    });

    test('observation is transparent: enable still succeeds exactly once', () => {
        diag.start();
        const success = jest.fn();
        h.cordova.exec(success, null, 'BackgroundMode', 'enable', []);
        expect(success).toHaveBeenCalledTimes(1);
    });
});
