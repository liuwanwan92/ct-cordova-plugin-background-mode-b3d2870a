/*
 * Test helper that captures DiagnosticLogger output for assertions.
 * Replaces the default AndroidLogAppender in tests.
 */

package de.appplant.cordova.plugin.background;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Captures all DiagnosticLogger output into an in-memory list.
 * Tests can then assert on log entries without needing logcat.
 */
public class TestLogAppender implements DiagnosticLogger.LogAppender {

    private final List<CapturedEntry> entries =
            Collections.synchronizedList(new ArrayList<>());

    /**
     * A captured log entry with all fields accessible for assertions.
     */
    public static class CapturedEntry {
        public final String tag;
        public final String message;
        public final ServiceState state;

        CapturedEntry(String tag, String message, ServiceState state) {
            this.tag = tag;
            this.message = message;
            this.state = state;
        }

        @Override
        public String toString() {
            return "[" + tag + "] " + message + " (state=" + state + ")";
        }
    }

    @Override
    public void append(String tag, String message, ServiceState state) {
        entries.add(new CapturedEntry(tag, message, state));
    }

    /**
     * Returns all captured entries.
     */
    public List<CapturedEntry> getEntries() {
        return new ArrayList<>(entries);
    }

    /**
     * Returns entries filtered by event name (extracted from message).
     */
    public List<CapturedEntry> getEntriesContaining(String substring) {
        List<CapturedEntry> filtered = new ArrayList<>();
        for (CapturedEntry entry : entries) {
            if (entry.message.contains(substring)) {
                filtered.add(entry);
            }
        }
        return filtered;
    }

    /**
     * Returns the total number of captured entries.
     */
    public int size() {
        return entries.size();
    }

    /**
     * Clears all captured entries.
     */
    public void clear() {
        entries.clear();
    }

    /**
     * Returns true if any captured message contains the substring.
     */
    public boolean contains(String substring) {
        for (CapturedEntry entry : entries) {
            if (entry.message.contains(substring)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the last captured entry, or null if empty.
     */
    public CapturedEntry last() {
        if (entries.isEmpty()) return null;
        return entries.get(entries.size() - 1);
    }

    /**
     * Installs this appender on the DiagnosticLogger singleton.
     * Call this in @Before of each test.
     */
    public static TestLogAppender install() {
        DiagnosticLogger.reset();
        TestLogAppender appender = new TestLogAppender();
        DiagnosticLogger.getInstance().setAppender(appender);
        return appender;
    }
}
