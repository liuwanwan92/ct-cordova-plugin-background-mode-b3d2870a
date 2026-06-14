/*
 * The diagnostic itself: drive the proxy through boot + a visibility change and
 * assert the deviation report surfaces the real gaps (double enable, missing
 * visibility wiring, absent error pathway, unregistered actions).
 */
const loadPlugin = require('./harness/loadPlugin');

describe('diagnostics: deviation report', () => {
    let h, diag;
    beforeEach(() => {
        h = loadPlugin.fresh({ platform: 'browser' });
        diag = require('../src/browser/BackgroundModeDiagnostics');
    });
    afterEach(() => { if (diag.isRunning()) diag.stop(); });

    const types = (report) => report.deviations.map((d) => d.type);
    const find = (report, type) => report.deviations.filter((d) => d.type === type);

    test('captures double-enable, missing visibility wiring, absent error pathway', () => {
        diag.start();
        h.bootToDeviceReady();
        h.setVisibility('hidden');
        const report = diag.report();

        expect(report.observed.eventOrder).toEqual(['enable', 'enable', 'activate']);

        const dbl = find(report, 'EVENT_DOUBLE_FIRE').find((d) => d.event === 'enable');
        expect(dbl).toBeDefined();
        expect(dbl.count).toBe(2);

        expect(types(report)).toContain('MISSING_VISIBILITY_WIRING');
        expect(types(report)).toContain('ERROR_PATHWAY_MISSING');

        const enableCall = report.observed.calls.find((c) => c.action === 'enable');
        expect(enableCall).toBeDefined();
        expect(enableCall.registered).toBe(true);
    });

    test('induced unregistered exec yields UNREGISTERED_ACTION + UNHANDLED_TARGET', () => {
        diag.start();
        h.bootToDeviceReady();
        // mirror www: error callback is null
        h.cordova.exec(jest.fn(), null, 'BackgroundModeExt', 'battery', []);
        const report = diag.report();

        const unreg = find(report, 'UNREGISTERED_ACTION')
            .find((d) => d.target === 'BackgroundModeExt.battery');
        expect(unreg).toBeDefined();

        const unhandled = find(report, 'UNHANDLED_TARGET').map((d) => d.target);
        expect(unhandled).toContain('BackgroundModeExt.battery');
        expect(unhandled).toContain('BackgroundMode.configure');
    });

    test('console output can be enabled', () => {
        const spy = jest.spyOn(console, 'log').mockImplementation(() => {});
        diag.start({ console: true });
        h.bootToDeviceReady();
        diag.report();
        expect(spy).toHaveBeenCalled();
        spy.mockRestore();
    });
});
