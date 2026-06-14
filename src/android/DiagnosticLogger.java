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

import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/**
 * Structured diagnostic logger for the background mode plugin.
 * All entries are tagged with a fixed tag for easy logcat filtering:
 *   adb logcat BGModeDiag:* *:S
 *
 * Internally maintains a ring buffer of recent log entries for
 * test assertions and diagnostic dumps.
 */
public class DiagnosticLogger {

    public static final String TAG = "BGModeDiag";

    /** Maximum number of log entries retained in the ring buffer. */
    private static final int MAX_ENTRIES = 64;

    private static DiagnosticLogger instance;

    private final LinkedList<LogEntry> entries = new LinkedList<>();
    private LogAppender appender;

    /**
     * Pluggable appender interface. Production uses AndroidLogAppender
     * (writes to logcat), tests use TestLogAppender (captures to list).
     */
    public interface LogAppender {
        void append(String tag, String message, ServiceState state);
    }

    /** Default appender that writes to Android logcat. */
    public static class AndroidLogAppender implements LogAppender {
        @Override
        public void append(String tag, String message, ServiceState state) {
            Log.d(tag, message);
        }
    }

    /** A single log entry in the ring buffer. */
    public static class LogEntry {
        private final long timestampMs;
        private final long elapsedRealtimeMs;
        private final ServiceState state;
        private final String event;
        private final String message;

        LogEntry(long timestampMs, long elapsedRealtimeMs,
                 ServiceState state, String event, String message)
        {
            this.timestampMs      = timestampMs;
            this.elapsedRealtimeMs = elapsedRealtimeMs;
            this.state            = state;
            this.event            = event;
            this.message          = message;
        }

        public long getTimestampMs() { return timestampMs; }
        public long getElapsedRealtimeMs() { return elapsedRealtimeMs; }
        public ServiceState getState() { return state; }
        public String getEvent() { return event; }
        public String getMessage() { return message; }

        @Override
        public String toString() {
            return "[" + state + "] " + event + " " + message
                    + " t=" + timestampMs + " elapsed=" + elapsedRealtimeMs;
        }
    }

    private DiagnosticLogger() {
        this.appender = new AndroidLogAppender();
    }

    /**
     * Returns the singleton instance.
     */
    public static synchronized DiagnosticLogger getInstance() {
        if (instance == null) {
            instance = new DiagnosticLogger();
        }
        return instance;
    }

    /**
     * Resets the singleton (for testing).
     */
    public static synchronized void reset() {
        if (instance != null) {
            synchronized (instance.entries) {
                instance.entries.clear();
            }
        }
        instance = null;
    }

    /**
     * Replaces the log appender (for testing).
     */
    public void setAppender(LogAppender appender) {
        this.appender = appender;
    }

    /**
     * Logs a diagnostic event with key-value pairs.
     *
     * @param event   Event name (e.g., "notification_built", "service_disconnected")
     * @param details Key-value pairs (e.g., "channel=xxx importance=LOW")
     */
    public static void log(String event, String details) {
        DiagnosticLogger logger = getInstance();
        ServiceState currentState = ServiceStateManager.getInstance().getCurrentState();

        long now = System.currentTimeMillis();
        long elapsed = getElapsedRealtime();

        String formatted = "[" + currentState + "] " + event
                + (details != null && !details.isEmpty() ? " " + details : "");

        LogEntry entry = new LogEntry(now, elapsed, currentState, event,
                details != null ? details : "");

        synchronized (logger.entries) {
            logger.entries.addLast(entry);
            while (logger.entries.size() > MAX_ENTRIES) {
                logger.entries.removeFirst();
            }
        }

        if (logger.appender != null) {
            logger.appender.append(TAG, formatted, currentState);
        }
    }

    /**
     * Logs a diagnostic event with no additional details.
     */
    public static void log(String event) {
        log(event, null);
    }

    /**
     * Returns a copy of recent log entries (up to MAX_ENTRIES).
     */
    public List<LogEntry> getRecentEntries() {
        synchronized (entries) {
            return new ArrayList<>(entries);
        }
    }

    /**
     * Returns entries filtered by event name.
     */
    public List<LogEntry> getEntriesByEvent(String event) {
        List<LogEntry> filtered = new ArrayList<>();
        synchronized (entries) {
            for (LogEntry entry : entries) {
                if (entry.getEvent().equals(event)) {
                    filtered.add(entry);
                }
            }
        }
        return filtered;
    }

    /**
     * Returns the number of entries currently in the buffer.
     */
    public int getEntryCount() {
        synchronized (entries) {
            return entries.size();
        }
    }

    /**
     * Clears all buffered entries.
     */
    public void clearEntries() {
        synchronized (entries) {
            entries.clear();
        }
    }

    /**
     * Gets elapsed realtime, abstracted for testability.
     * In production uses android.os.SystemClock, falls back to
     * System.currentTimeMillis() if unavailable.
     */
    private static long getElapsedRealtime() {
        try {
            return android.os.SystemClock.elapsedRealtime();
        } catch (Exception e) {
            return System.currentTimeMillis();
        }
    }
}
