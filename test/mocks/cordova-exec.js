/**
 * ExecRecorder — mock for require('cordova/exec') and global cordova.exec.
 *
 * Records every call with: index, successCb, errorCb, service, action, args.
 * Provides methods to flush (invoke) pending callbacks deterministically.
 */

class ExecRecorder {
    constructor() {
        this.calls = [];
        this.pendingCallbacks = [];
    }

    /**
     * The actual mock function — called in place of cordova.exec().
     */
    dispatch(successCb, errorCb, service, action, args) {
        const entry = {
            index: this.calls.length,
            successCb: successCb,
            errorCb: errorCb,
            service: service,
            action: action,
            args: JSON.parse(JSON.stringify(args || [])),
            resolved: false
        };
        this.calls.push(entry);
        this.pendingCallbacks.push(entry);
    }

    /**
     * Flush all pending success callbacks synchronously (deterministic).
     */
    flushSuccess() {
        const pending = this.pendingCallbacks.slice();
        this.pendingCallbacks = [];
        for (const entry of pending) {
            if (typeof entry.successCb === 'function') {
                entry.resolved = true;
                entry.successCb();
            }
        }
        return pending;
    }

    /**
     * Flush a specific call by index (success callback).
     */
    flushCall(index) {
        const entry = this.calls[index];
        if (entry && !entry.resolved) {
            entry.resolved = true;
            this.pendingCallbacks = this.pendingCallbacks.filter(function (e) {
                return e !== entry;
            });
            if (typeof entry.successCb === 'function') {
                entry.successCb();
            }
        }
    }

    /**
     * Simulate native error for a specific call.
     * Returns true if the error callback was actually invoked.
     */
    flushError(index, errorMessage) {
        const entry = this.calls[index];
        if (entry && !entry.resolved) {
            entry.resolved = true;
            this.pendingCallbacks = this.pendingCallbacks.filter(function (e) {
                return e !== entry;
            });
            if (typeof entry.errorCb === 'function') {
                entry.errorCb(errorMessage);
                return true;
            }
            // errorCb is null — error silently swallowed (diagnostic finding F2)
            return false;
        }
        return false;
    }

    /**
     * Get all calls matching a service and optional action.
     */
    getCallsFor(service, action) {
        return this.calls.filter(function (c) {
            if (action !== undefined) {
                return c.service === service && c.action === action;
            }
            return c.service === service;
        });
    }

    getCallCount() {
        return this.calls.length;
    }

    getUnresolvedCount() {
        return this.pendingCallbacks.length;
    }

    getNullErrorCallbackCount() {
        return this.calls.filter(function (c) {
            return c.errorCb === null || c.errorCb === undefined;
        }).length;
    }

    reset() {
        this.calls = [];
        this.pendingCallbacks = [];
    }
}

module.exports = ExecRecorder;
