/**
 * module-factory — provides fresh instances of the plugin modules with clean state.
 *
 * Uses Jest's module cache invalidation to re-require from source.
 * This is necessary because www/background-mode.js has module-level side effects
 * (channel subscriptions, state initialization).
 */

var path = require('path');

var PLUGIN_PATH = path.resolve(__dirname, '../../www/background-mode');
var PROXY_PATH = path.resolve(__dirname, '../../src/browser/BackgroundModeProxy');

/**
 * Load a fresh copy of the main plugin module with clean state.
 * Must be called after setupCordovaGlobals().
 *
 * @param {Object} mocks - The object returned by setupCordovaGlobals()
 * @param {string} platform - The platform to simulate ('browser', 'Android', 'iOS')
 * @returns {Object} The freshly loaded plugin module
 */
function loadPluginModule(mocks, platform) {
    if (!platform) platform = 'browser';

    // Set platform before load — _pluginInitialize reads device.platform
    global.device.platform = platform;

    // Clear module cache so background-mode.js re-evaluates
    jest.resetModules();

    // Re-apply mocks after resetModules clears them
    jest.mock('cordova/channel', function () {
        return mocks.channelSystem;
    }, { virtual: true });

    jest.mock('cordova/exec', function () {
        return global.cordova.exec;
    }, { virtual: true });

    // Load the actual plugin — this triggers channel subscriptions
    var plugin = require(PLUGIN_PATH);

    return plugin;
}

/**
 * Load a fresh copy of the browser proxy module.
 * Must be called after setupCordovaGlobals().
 *
 * @returns {Object} The proxy exports object registered via commandProxy.add
 */
function loadBrowserProxy() {
    jest.resetModules();
    // The proxy accesses global.cordova.commandProxy at load time
    require(PROXY_PATH);
    // Return the proxy object that was registered
    return global.cordova.commandProxy.add.mock.calls.length > 0
        ? global.cordova.commandProxy.add.mock.calls[
            global.cordova.commandProxy.add.mock.calls.length - 1
        ][1]
        : null;
}

module.exports = {
    loadPluginModule: loadPluginModule,
    loadBrowserProxy: loadBrowserProxy
};
