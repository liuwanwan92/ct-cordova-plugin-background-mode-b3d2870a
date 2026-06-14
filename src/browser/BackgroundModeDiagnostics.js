/*
 Copyright 2013 Sebastián Katzer

 Licensed to the Apache Software Foundation (ASF) under one
 or more contributor license agreements.  See the NOTICE file
 distributed with this work for additional information
 regarding copyright ownership.  The ASF licenses this file
 to you under the Apache License, Version 2.0 (the
 "License"); you may not use this file except in compliance
 with the License.  You may obtain a copy of the License at

 http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing,
 software distributed under the License is distributed on an
 "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 KIND, either express or implied.  See the License for the
 specific language governing permissions and limitations
 under the License.
 */

/**
 * Opt-in, reversible diagnostics for the BackgroundMode BROWSER proxy.
 *
 * It records, across the page lifecycle, the CALL ORDER of proxy actions and
 * plugin events, CALLBACK / LISTENER RESIDUE, and FAILURE information, then
 * reports where the proxy DEVIATES from BackgroundModeContract.
 *
 * It is OFF by default: this module has no side effects on load and touches
 * nothing until start() is called explicitly. start() saves the originals and
 * installs delegating wrappers; stop() restores the exact originals, so the
 * normal local-preview path is byte-identical whenever diagnostics is off, and
 * the diagnostic itself leaves no residue.
 */
(function () {
    'use strict';

    function getGlobal() {
        if (typeof window !== 'undefined') return window;
        if (typeof global !== 'undefined') return global;
        return this;
    }

    function getCordova() {
        if (typeof cordova !== 'undefined') return cordova;
        var g = getGlobal();
        return g ? g.cordova : undefined;
    }

    function resolveContract(opts) {
        if (opts && opts.contract) return opts.contract;
        var cdv = getCordova();
        if (cdv && cdv.plugins && cdv.plugins.backgroundMode && cdv.plugins.backgroundMode.contract) {
            return cdv.plugins.backgroundMode.contract;
        }
        var g = getGlobal();
        if (g && g.BackgroundModeContract) return g.BackgroundModeContract;
        try { return require('./BackgroundModeContract'); } catch (e) {}
        return null;
    }

    function freshRecorder() {
        return { seq: 0, calls: [], events: [], signals: [] };
    }

    function snapshotRegistry(cdv, contract) {
        var snap = {};
        var cp = cdv && cdv.commandProxy;
        var targets = (contract && contract.execTargets) ? contract.execTargets : {};
        for (var svc in targets) {
            if (!targets.hasOwnProperty(svc)) continue;
            var actions = targets[svc];
            for (var i = 0; i < actions.length; i++) {
                var action = actions[i];
                var handler = (cp && typeof cp.get === 'function') ? cp.get(svc, action) : undefined;
                var kind;
                if (handler) kind = 'registered';
                else if (handler === null) kind = 'unknown-service';   // upstream: missing service -> null
                else kind = 'unknown-action';                          // upstream: known service, missing action -> undefined
                snap[svc + '.' + action] = kind;
            }
        }
        return snap;
    }

    function snapshotListeners(target) {
        var out = {};
        var l = target && target._listener;
        if (!l) return out;
        for (var ev in l) {
            if (l.hasOwnProperty(ev)) out[ev] = (l[ev] && l[ev].length) || 0;
        }
        return out;
    }

    // Module-level state. `state` is null whenever diagnostics is OFF.
    var state = null;
    var lastRun = null;

    function start(opts) {
        opts = opts || {};
        if (state) return api; // idempotent

        var cdv = getCordova();
        if (!cdv) throw new Error('BackgroundModeDiagnostics.start: cordova is not available');

        var target = opts.target || (cdv.plugins && cdv.plugins.backgroundMode);
        if (!target) throw new Error('BackgroundModeDiagnostics.start: cordova.plugins.backgroundMode is not available');

        var contract = resolveContract(opts);
        var recorder = freshRecorder();

        var savedExec = cdv.exec;
        var savedFireEvent = target.fireEvent;

        // --- wrap cordova.exec: the www -> native boundary (every action) ---
        var execWrapper = function (success, error, service, action, args) {
            var cp = cdv.commandProxy;
            var handler = (cp && typeof cp.get === 'function') ? cp.get(service, action) : undefined;
            var record = {
                seq: recorder.seq++,
                service: service,
                action: action,
                args: args,
                hadSuccessCb: typeof success === 'function',
                hadErrorCb: typeof error === 'function',
                registered: !!handler,
                successCount: 0,
                errorCount: 0,
                outcome: 'none'
            };
            recorder.calls.push(record);

            // Preserve exact semantics: only wrap a callback that was actually a
            // function (never substitute a function where www passed null).
            var wrappedSuccess = (typeof success === 'function') ? function () {
                record.successCount++;
                record.outcome = record.errorCount ? 'error' : 'success';
                return success.apply(this, arguments);
            } : success;

            var wrappedError = (typeof error === 'function') ? function () {
                record.errorCount++;
                record.outcome = 'error';
                return error.apply(this, arguments);
            } : error;

            return savedExec.call(this, wrappedSuccess, wrappedError, service, action, args);
        };
        execWrapper.__bgmDiag = true;

        // --- wrap fireEvent: events bypass exec ---
        var fireWrapper = function (event) {
            var l = target._listener && target._listener[event];
            recorder.events.push({
                seq: recorder.seq++,
                name: event,
                args: Array.prototype.slice.call(arguments, 1),
                hadListeners: !!(l && l.length)
            });
            return savedFireEvent.apply(this, arguments);
        };
        fireWrapper.__bgmDiag = true;

        cdv.exec = execWrapper;
        target.fireEvent = fireWrapper;

        // --- passive page-lifecycle listeners (recording only; removed on stop) ---
        var onVisibility = null, onPageHide = null, docRef = null, winRef = null;
        var g = getGlobal();
        if (typeof document !== 'undefined') {
            docRef = document;
            onVisibility = function () {
                recorder.signals.push({
                    seq: recorder.seq++,
                    type: 'visibilitychange',
                    state: document.visibilityState
                });
            };
            docRef.addEventListener('visibilitychange', onVisibility, false);
        }
        if (g && typeof g.addEventListener === 'function') {
            winRef = g;
            onPageHide = function () {
                recorder.signals.push({ seq: recorder.seq++, type: 'pagehide' });
            };
            winRef.addEventListener('pagehide', onPageHide, false);
        }

        state = {
            cdv: cdv,
            target: target,
            contract: contract,
            recorder: recorder,
            savedExec: savedExec,
            savedFireEvent: savedFireEvent,
            registrySnapshot: snapshotRegistry(cdv, contract),
            listenerBaseline: snapshotListeners(target),
            onVisibility: onVisibility,
            onPageHide: onPageHide,
            docRef: docRef,
            winRef: winRef,
            console: !!opts.console
        };

        return api;
    }

    function stop() {
        if (!state) return null;
        var s = state;
        s.cdv.exec = s.savedExec;
        s.target.fireEvent = s.savedFireEvent;
        if (s.docRef && s.onVisibility) s.docRef.removeEventListener('visibilitychange', s.onVisibility, false);
        if (s.winRef && s.onPageHide) s.winRef.removeEventListener('pagehide', s.onPageHide, false);
        lastRun = {
            recorder: s.recorder,
            contract: s.contract,
            registrySnapshot: s.registrySnapshot,
            listenerBaseline: s.listenerBaseline,
            target: s.target,
            console: s.console
        };
        state = null;
        return s.recorder;
    }

    function reset() {
        if (!state) return;
        state.recorder.seq = 0;
        state.recorder.calls.length = 0;
        state.recorder.events.length = 0;
        state.recorder.signals.length = 0;
    }

    function isRunning() {
        return !!state;
    }

    function computeResidue(ctx) {
        var now = snapshotListeners(ctx.target);
        var base = ctx.listenerBaseline || {};
        var residue = {};
        for (var ev in now) {
            if (!now.hasOwnProperty(ev)) continue;
            var delta = now[ev] - (base[ev] || 0);
            if (delta > 0) residue[ev] = delta;
        }
        return residue;
    }

    function eventCounts(recorder) {
        var counts = {};
        for (var i = 0; i < recorder.events.length; i++) {
            var name = recorder.events[i].name;
            counts[name] = (counts[name] || 0) + 1;
        }
        return counts;
    }

    function computeDeviations(ctx) {
        var d = [];
        var recorder = ctx.recorder;
        var contract = ctx.contract || {};
        var snap = ctx.registrySnapshot || {};
        var counts = eventCounts(recorder);

        // 1. UNHANDLED_TARGET — execTargets with no handler (latent contract gap).
        for (var key in snap) {
            if (!snap.hasOwnProperty(key)) continue;
            if (snap[key] !== 'registered') {
                d.push({ type: 'UNHANDLED_TARGET', target: key, kind: snap[key] });
            }
        }

        // 2. UNREGISTERED_ACTION — an exec actually hit a missing handler.
        for (var i = 0; i < recorder.calls.length; i++) {
            var c = recorder.calls[i];
            if (!c.registered) {
                d.push({ type: 'UNREGISTERED_ACTION', target: c.service + '.' + c.action, seq: c.seq });
            }
        }

        // 3. CALLBACK_RULE_VIOLATION — a registered action not invoking exactly one callback.
        if (contract.rules && contract.rules.exactlyOneCallbackPerRegisteredAction) {
            for (var j = 0; j < recorder.calls.length; j++) {
                var rc = recorder.calls[j];
                var total = rc.successCount + rc.errorCount;
                if (rc.registered && total !== 1) {
                    d.push({ type: 'CALLBACK_RULE_VIOLATION', target: rc.service + '.' + rc.action, seq: rc.seq, callbacks: total });
                }
            }
        }

        // 4. EVENT_DOUBLE_FIRE — a documented event emitted more than once.
        for (var ev2 in counts) {
            if (counts.hasOwnProperty(ev2) && counts[ev2] > 1) {
                d.push({ type: 'EVENT_DOUBLE_FIRE', event: ev2, count: counts[ev2] });
            }
        }

        // 5. ERROR_PATHWAY_MISSING — contract requires an error pathway, but this
        //    run provided no error callback and never emitted 'failure'.
        if (contract.rules && contract.rules.errorPathwayMustExist && recorder.calls.length > 0) {
            var anyErrorCb = false;
            for (var a = 0; a < recorder.calls.length; a++) {
                if (recorder.calls[a].hadErrorCb) { anyErrorCb = true; break; }
            }
            if (!anyErrorCb && !counts.failure) {
                d.push({ type: 'ERROR_PATHWAY_MISSING' });
            }
        }

        // 6. MISSING_VISIBILITY_WIRING — page went hidden but no deactivate followed.
        if (contract.lifecycle && contract.lifecycle.activeTracksPageVisibility) {
            var hiddenSeq = -1;
            for (var s2 = 0; s2 < recorder.signals.length; s2++) {
                var sig = recorder.signals[s2];
                if ((sig.type === 'visibilitychange' && sig.state === 'hidden') || sig.type === 'pagehide') {
                    hiddenSeq = sig.seq;
                    break;
                }
            }
            if (hiddenSeq >= 0) {
                var deactivatedAfter = false;
                for (var e2 = 0; e2 < recorder.events.length; e2++) {
                    if (recorder.events[e2].name === 'deactivate' && recorder.events[e2].seq > hiddenSeq) {
                        deactivatedAfter = true;
                        break;
                    }
                }
                if (!deactivatedAfter) {
                    d.push({ type: 'MISSING_VISIBILITY_WIRING', sinceSeq: hiddenSeq });
                }
            }
        }

        return d;
    }

    function printReport(result) {
        if (typeof console === 'undefined' || !console.log) return;
        console.log('=== BackgroundMode browser-proxy diagnostics ===');
        console.log('call order:',
            result.observed.calls.map(function (c) { return c.service + '.' + c.action + '(' + c.outcome + ')'; }).join(' -> ') || '(none)');
        console.log('event order:', result.observed.eventOrder.join(' -> ') || '(none)');
        console.log('listener residue:', JSON.stringify(result.observed.listenerResidue));
        if (!result.deviations.length) {
            console.log('deviations: none');
        } else {
            console.log('deviations (' + result.deviations.length + '):');
            for (var i = 0; i < result.deviations.length; i++) {
                console.log('  - ' + JSON.stringify(result.deviations[i]));
            }
        }
        console.log('================================================');
    }

    function report(opts) {
        opts = opts || {};
        var ctx = state ? state : lastRun;
        if (!ctx) throw new Error('BackgroundModeDiagnostics.report: nothing recorded; call start() first');

        var recorder = ctx.recorder;
        var observed = {
            calls: recorder.calls,
            events: recorder.events,
            signals: recorder.signals,
            eventOrder: recorder.events.map(function (e) { return e.name; }),
            registrySnapshot: ctx.registrySnapshot,
            listenerResidue: computeResidue(ctx),
            isActiveAtReport: (ctx.target && typeof ctx.target.isActive === 'function') ? ctx.target.isActive() : undefined,
            isEnabledAtReport: (ctx.target && typeof ctx.target.isEnabled === 'function') ? ctx.target.isEnabled() : undefined
        };
        var deviations = computeDeviations(ctx);
        var result = {
            observed: observed,
            deviations: deviations,
            summary: {
                calls: recorder.calls.length,
                events: recorder.events.length,
                deviations: deviations.length
            }
        };

        var doConsole = (opts.console !== undefined) ? opts.console : (state ? state.console : false);
        if (doConsole) printReport(result);
        return result;
    }

    var api = {
        start: start,
        stop: stop,
        reset: reset,
        report: report,
        isRunning: isRunning
    };

    if (typeof module !== 'undefined' && module.exports) {
        module.exports = api;
    } else {
        var g = getGlobal();
        if (g) g.BackgroundModeDiagnostics = api;
    }
}());
