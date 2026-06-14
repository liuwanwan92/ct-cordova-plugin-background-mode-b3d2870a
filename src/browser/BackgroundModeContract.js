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
 * Declarative description of what the BackgroundMode browser platform is
 * EXPECTED to honour. It is the single source of truth shared by the runtime
 * diagnostics (BackgroundModeDiagnostics) and the test-suite, so both judge the
 * proxy against the exact same contract.
 *
 * This file is DATA ONLY — it has no behaviour and no side effects, so loading
 * it can never affect the normal (local-preview) code path.
 *
 * UMD: exported via module.exports under CommonJS/Jest, and assigned onto the
 * global (window) when loaded as a plain browser script / cordova js-module.
 */
(function (root) {
    'use strict';

    var CONTRACT = {
        // Services + actions the browser proxy actually claims to handle.
        registeredServices: {
            BackgroundMode: ['enable', 'disable']
        },

        // The full surface the www layer (background-mode.js) may exec(). Actions
        // here that are not in registeredServices are latent contract gaps on the
        // browser platform (today gated behind `_isAndroid` in www).
        execTargets: {
            BackgroundMode: ['enable', 'disable', 'configure'],
            BackgroundModeExt: [
                'webview', 'battery', 'appstart', 'background',
                'foreground', 'tasklist', 'dimmed', 'wakeup', 'unlock'
            ]
        },

        // The documented event set (see README): enable / disable / activate /
        // deactivate / failure.
        events: ['enable', 'disable', 'activate', 'deactivate', 'failure'],

        // Page-lifecycle expectation: active-state should track real page
        // visibility, i.e. going hidden should eventually deactivate.
        lifecycle: {
            activeTracksPageVisibility: true,
            hiddenSignals: ['visibilitychange:hidden', 'pagehide']
        },

        // Generic Cordova-proxy rules.
        rules: {
            // Each exec'd action on a registered service must invoke exactly one
            // of success/error.
            exactlyOneCallbackPerRegisteredAction: true,
            // A 'failure' must be emittable (an error pathway must exist).
            errorPathwayMustExist: true
        }
    };

    if (typeof module !== 'undefined' && module.exports) {
        module.exports = CONTRACT;
    } else {
        root.BackgroundModeContract = CONTRACT;
    }
}(typeof window !== 'undefined' ? window : this));
