/*
 * Test double for cordova's commandProxy registry, modelled on
 * cordova-js src/common/exec/proxy.js:
 *   - add(id, obj) stores and returns the proxy object
 *   - get(service, action): unknown service -> null;
 *                           known service / unknown action -> undefined
 *
 * Factory returns a fresh registry so each test world is isolated.
 */
module.exports = function makeCommandProxy() {
    var registry = {};

    return {
        add: function (id, proxyObj) {
            registry[id] = proxyObj;
            return proxyObj;
        },
        remove: function (id) {
            var proxy = registry[id];
            delete registry[id];
            registry[id] = null;
            return proxy;
        },
        get: function (service, action) {
            return registry[service] ? registry[service][action] : null;
        },
        _registry: registry
    };
};
