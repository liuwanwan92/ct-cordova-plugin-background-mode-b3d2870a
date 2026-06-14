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

package de.appplant.cordova.plugin.background;

/**
 * Represents the lifecycle state of the foreground service.
 * This enum serves as the single source of truth for service state,
 * replacing scattered boolean flags that could disagree with each other.
 */
public enum ServiceState {

    /** Service is not bound and not created. Initial state. */
    IDLE,

    /** bindService/startService has been called, waiting for onServiceConnected. */
    STARTING,

    /** Service is connected, startForeground has been executed. Genuinely running. */
    RUNNING,

    /** unbind/stop has been called, waiting for onDestroy. */
    STOPPING,

    /** System killed the service and START_STICKY restarted it with null intent. */
    STICKY_RESTART,

    /** Service start failed or connection was lost without recovery. */
    ERROR
}
