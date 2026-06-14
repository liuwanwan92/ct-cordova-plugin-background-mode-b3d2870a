/*
 * Characterization of the page-lifecycle gap and listener residue: on the
 * browser platform the proxy never reacts to visibility changes (isActive stays
 * true), and there is no full teardown of registered listeners.
 */
const loadPlugin = require('./harness/loadPlugin');

describe('characterization: page-lifecycle not wired + listener residue', () => {
    let h;
    beforeEach(() => { h = loadPlugin.fresh({ platform: 'browser' }); });

    test('going hidden does not change active state or emit (de)activate', () => {
        h.bootToDeviceReady();

        const events = [];
        h.api.on('activate', () => events.push('activate'));
        h.api.on('deactivate', () => events.push('deactivate'));

        h.setVisibility('hidden');
        h.pagehide();

        expect(h.api.isActive()).toBe(true); // stuck true on browser
        expect(events).toEqual([]);          // no reaction to visibility
    });

    test('registered listeners persist; only un() removes, no full teardown API', () => {
        const fn = () => {};
        h.api.on('enable', fn);

        expect(h.api._listener.enable).toBeDefined();
        expect(h.api._listener.enable.length).toBeGreaterThan(0);
        expect(typeof h.api.destroy).not.toBe('function'); // no reset-all exists

        h.api.un('enable', fn);
        expect(h.api._listener.enable.length).toBe(0);
    });
});
