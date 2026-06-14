/**
 * setupCordovaGlobals — sets up all global objects that Cordova normally provides.
 *
 * Must be called BEFORE requiring www/background-mode.js.
 *
 * Injects:
 *   global.cordova  (with exec, commandProxy)
 *   global.device   (with platform)
 *   global.window   (for listener scope defaults)
 */

var ExecRecorder = require('./cordova-exec');
var ChannelSystem = require('./cordova-channel');

function setupCordovaGlobals(platform) {
    if (!platform) platform = 'browser';

    var execRecorder = new ExecRecorder();
    var channelSystem = new ChannelSystem();

    // The commandProxy registry
    var proxyRegistry = {};
    var commandProxy = {
        add: jest.fn(function (service, proxy) {
            proxyRegistry[service] = proxy;
        }),
        get: jest.fn(function (service) {
            return proxyRegistry[service];
        })
    };

    // Build the global cordova object
    global.cordova = {
        exec: jest.fn(function () {
            execRecorder.dispatch.apply(execRecorder, arguments);
        }),
        commandProxy: commandProxy
    };

    // device global (normally provided by cordova-plugin-device)
    global.device = {
        platform: platform,
        available: true,
        version: '10.0',
        model: 'TestDevice',
        cordova: '10.0.0'
    };

    // window global (for listener scope defaults)
    if (typeof global.window === 'undefined') {
        global.window = global;
    }

    // document mock for overrideBackButton
    if (!global.document) {
        global.document = {
            addEventListener: jest.fn()
        };
    }

    return {
        execRecorder: execRecorder,
        channelSystem: channelSystem,
        commandProxy: commandProxy,
        proxyRegistry: proxyRegistry
    };
}

module.exports = { setupCordovaGlobals: setupCordovaGlobals };
