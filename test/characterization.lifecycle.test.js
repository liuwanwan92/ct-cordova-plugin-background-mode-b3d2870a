/*
 * Characterization (golden master) of the init -> deviceready event sequence on
 * the browser platform. Encodes the CURRENT reality, including the known
 * double-fire of 'enable' and the fact that 'deactivate'/'failure' never fire.
 * Any drift here is a deliberate behavioural change and should alarm.
 */
const loadPlugin = require('./harness/loadPlugin');

describe('characterization: lifecycle event order (golden master)', () => {
    let h;
    beforeEach(() => { h = loadPlugin.fresh({ platform: 'browser' }); });

    test('enable fires twice, activate once; deactivate/failure never', () => {
        const seen = [];
        h.api.on('enable', () => seen.push('enable'));
        h.api.on('activate', () => seen.push('activate'));
        h.api.on('deactivate', () => seen.push('deactivate'));
        h.api.on('failure', () => seen.push('failure'));

        h.bootToDeviceReady();

        expect(seen).toEqual(['enable', 'enable', 'activate']);
        expect(seen).not.toContain('deactivate');
        expect(seen).not.toContain('failure');
        expect(h.api.isEnabled()).toBe(true);
        expect(h.api.isActive()).toBe(true);
    });
});
