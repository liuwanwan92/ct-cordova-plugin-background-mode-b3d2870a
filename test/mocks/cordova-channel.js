/**
 * ChannelSystem — mock for cordova/channel.
 *
 * Simulates cordova/channel with subscriber tracking and manual firing.
 * Lets tests control exactly when each lifecycle event fires.
 */

class ChannelMock {
    constructor(name) {
        this.name = name;
        this.subscribers = [];
    }

    subscribe(fn) {
        if (typeof fn === 'function') {
            this.subscribers.push(fn);
        }
    }

    unsubscribe(fn) {
        this.subscribers = this.subscribers.filter(function (f) {
            return f !== fn;
        });
    }

    fire() {
        var subs = this.subscribers.slice();
        for (var i = 0; i < subs.length; i++) {
            subs[i]();
        }
    }

    getSubscriberCount() {
        return this.subscribers.length;
    }

    reset() {
        this.subscribers = [];
    }
}

class ChannelSystem {
    constructor() {
        this.onCordovaReady = new ChannelMock('onCordovaReady');
        this.onCordovaInfoReady = new ChannelMock('onCordovaInfoReady');
        this.deviceready = new ChannelMock('deviceready');
    }

    /**
     * Simulate full Cordova boot sequence deterministically.
     */
    fireFullBootSequence() {
        this.onCordovaReady.fire();
        this.onCordovaInfoReady.fire();
        this.deviceready.fire();
    }

    /**
     * Fire channels up to and including the named one.
     */
    fireUpTo(channelName) {
        this.onCordovaReady.fire();
        if (channelName === 'onCordovaReady') return;
        this.onCordovaInfoReady.fire();
        if (channelName === 'onCordovaInfoReady') return;
        this.deviceready.fire();
    }

    reset() {
        this.onCordovaReady.reset();
        this.onCordovaInfoReady.reset();
        this.deviceready.reset();
    }
}

module.exports = ChannelSystem;
