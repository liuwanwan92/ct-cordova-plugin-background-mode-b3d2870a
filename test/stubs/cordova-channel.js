/*
 * Test double for `cordova/channel`. Channels are "sticky": subscribing after
 * the channel has fired runs the callback immediately. This reproduces the
 * nested subscribe in www/background-mode.js (onCordovaReady ->
 * onCordovaInfoReady) deterministically.
 *
 * Exported as a singleton; tests call jest.resetModules() between cases so each
 * test world gets a fresh, unfired set of channels.
 */
function Channel() {
    this.subs = [];
    this.fired = false;
}

Channel.prototype.subscribe = function (fn) {
    if (typeof fn !== 'function') return;
    if (this.fired) { fn(); return; }
    this.subs.push(fn);
};

Channel.prototype.fire = function () {
    this.fired = true;
    var subs = this.subs.slice();
    for (var i = 0; i < subs.length; i++) {
        subs[i]();
    }
};

module.exports = {
    onCordovaReady: new Channel(),
    onCordovaInfoReady: new Channel(),
    deviceready: new Channel(),
    Channel: Channel
};
