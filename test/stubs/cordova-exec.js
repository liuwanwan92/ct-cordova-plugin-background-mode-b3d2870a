/*
 * Test double for `cordova/exec` on the BROWSER platform, modelled on
 * cordova-browser's exec: look the handler up via commandProxy.get and, if
 * present, invoke it inside try/catch (routing exceptions to the error
 * callback); otherwise surface a "Missing Command Error".
 *
 * Fidelity note: the exact missing-proxy behaviour (route-to-error vs
 * console-log-only) varies across cordova-browser versions. The suite's
 * assertions deliberately key off platform-true invariants (registry snapshot;
 * "success not called" for unhandled actions; "exactly one success / zero error"
 * for registered actions) rather than any specific message string, so this
 * branch can be aligned to the project's actual cordova-browser without
 * breaking tests.
 */
module.exports = function exec(success, error, service, action, args) {
    var g = (typeof global !== 'undefined') ? global : window;
    var cdv = g && g.cordova;
    var proxy = (cdv && cdv.commandProxy && typeof cdv.commandProxy.get === 'function')
        ? cdv.commandProxy.get(service, action)
        : null;

    args = args || [];

    if (proxy) {
        try {
            proxy(success, error, args);
        } catch (e) {
            if (typeof error === 'function') error(e);
        }
        return;
    }

    // No handler registered for this service/action.
    var message = 'Missing Command Error: ' + service + '.' + action;
    if (typeof error === 'function') {
        error(message);
    } else if (typeof console !== 'undefined' && console.log) {
        console.log(message);
    }
};
