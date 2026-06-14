/*
 * Test harness that builds one clean "cordova world" per test and loads the
 * BackgroundMode browser proxy + www API into it, with helpers to drive the
 * init -> deviceready sequence and simulate page-visibility changes.
 *
 * Usage:
 *   const loadPlugin = require('../harness/loadPlugin');
 *   let h;
 *   beforeEach(() => { h = loadPlugin.fresh({ platform: 'browser' }); });
 */

const PROXY_PATH = '../../src/browser/BackgroundModeProxy.js';
const WWW_PATH = '../../www/background-mode.js';

exports.fresh = function (opts) {
    opts = opts || {};

    // Clears the module registry so www's module-level state (_listener,
    // _isEnabled, ...) and the sticky channel singleton are recreated per test.
    jest.resetModules();

    const makeCommandProxy = require('../stubs/cordova-commandProxy');
    const exec = require('cordova/exec');      // mapped to test/stubs/cordova-exec.js
    const channel = require('cordova/channel'); // mapped to test/stubs/cordova-channel.js

    global.device = { platform: opts.platform || 'browser' };
    global.cordova = {
        exec: exec,
        commandProxy: makeCommandProxy(),
        callbackId: 0,
        plugins: {}
    };

    // Proxy first so it registers BackgroundMode before www calls enable().
    require(PROXY_PATH);
    const api = require(WWW_PATH);
    global.cordova.plugins.backgroundMode = api;

    function setVisibility(stateStr) {
        // jsdom's visibilityState/hidden getters are read-only; override them.
        Object.defineProperty(document, 'visibilityState', {
            configurable: true,
            get: function () { return stateStr; }
        });
        Object.defineProperty(document, 'hidden', {
            configurable: true,
            get: function () { return stateStr === 'hidden'; }
        });
        document.dispatchEvent(new Event('visibilitychange'));
    }

    return {
        api: api,
        channel: channel,
        cordova: global.cordova,
        commandProxy: global.cordova.commandProxy,
        exec: exec,

        // Fire the three channels in the real order; reproduces the boot path:
        //   onCordovaReady    -> subscribes onCordovaInfoReady
        //   onCordovaInfoReady-> _pluginInitialize (enable() -> success -> fireEvent('enable'))
        //   deviceready       -> fireEvent('enable') again + fireEvent('activate')
        bootToDeviceReady: function () {
            channel.onCordovaReady.fire();
            channel.onCordovaInfoReady.fire();
            channel.deviceready.fire();
        },

        setVisibility: setVisibility,
        pagehide: function () { window.dispatchEvent(new Event('pagehide')); }
    };
};
