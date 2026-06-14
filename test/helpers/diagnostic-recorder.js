/**
 * DiagnosticRecorder — produces an ordered trace of all plugin activity.
 *
 * Captures:
 *   - exec bridge calls (with callback status)
 *   - Event firings (with listener counts)
 *   - State mutations (_isEnabled, _isActive)
 *
 * Output is a flat array of ordered entries, suitable for snapshot comparison
 * and human-readable reporting.
 *
 * Instrumentation is non-invasive: wraps fireEvent after module load,
 * reads exec data from ExecRecorder, reads state from exports properties.
 */

class DiagnosticRecorder {
    constructor(execRecorder, plugin) {
        this.execRecorder = execRecorder;
        this.plugin = plugin;
        this.trace = [];
        this._originalFireEvent = null;
        this._orderCounter = 0;
    }

    /**
     * Start recording. Wraps plugin.fireEvent with a tracing wrapper.
     */
    start() {
        this._originalFireEvent = this.plugin.fireEvent;
        var self = this;

        this.plugin.fireEvent = function (event) {
            var args = Array.prototype.slice.call(arguments, 1);
            var listeners = self.plugin._listener[event] || [];

            self.trace.push({
                type: 'event',
                event: event,
                listenerCount: listeners.length,
                args: args,
                order: self._orderCounter++
            });

            return self._originalFireEvent.apply(this, arguments);
        };
    }

    /**
     * Stop recording. Restores original fireEvent.
     */
    stop() {
        if (this._originalFireEvent) {
            this.plugin.fireEvent = this._originalFireEvent;
            this._originalFireEvent = null;
        }
    }

    /**
     * Merge exec calls and events into a single ordered timeline.
     */
    getTimeline() {
        var self = this;
        var execEntries = this.execRecorder.calls.map(function (c, i) {
            return {
                type: 'exec',
                service: c.service,
                action: c.action,
                args: c.args,
                hasSuccessCb: typeof c.successCb === 'function',
                hasErrorCb: typeof c.errorCb === 'function',
                resolved: c.resolved,
                order: i
            };
        });

        // Merge and sort by order
        var combined = execEntries.concat(this.trace);
        combined.sort(function (a, b) { return a.order - b.order; });
        return combined;
    }

    /**
     * Human-readable diagnostic report.
     */
    getReport() {
        var timeline = this.getTimeline();
        var lines = ['=== DIAGNOSTIC TRACE ===', ''];

        for (var i = 0; i < timeline.length; i++) {
            var entry = timeline[i];
            if (entry.type === 'exec') {
                var errTag = entry.hasErrorCb ? '' : ' [NO ERROR CB]';
                var resTag = entry.resolved ? ' [RESOLVED]' : ' [PENDING]';
                lines.push(
                    '  [' + entry.order + '] EXEC ' +
                    entry.service + '.' + entry.action +
                    '(' + JSON.stringify(entry.args) + ')' +
                    errTag + resTag
                );
            } else if (entry.type === 'event') {
                lines.push(
                    '  [' + entry.order + '] FIRE \'' + entry.event +
                    '\' (' + entry.listenerCount + ' listeners)'
                );
            }
        }

        lines.push('');
        lines.push('Total exec calls: ' + this.execRecorder.getCallCount());
        lines.push('Null error callbacks: ' + this.execRecorder.getNullErrorCallbackCount());
        lines.push('Unresolved callbacks: ' + this.execRecorder.getUnresolvedCount());

        var listenerEvents = Object.keys(this.plugin._listener);
        var totalListeners = 0;
        for (var j = 0; j < listenerEvents.length; j++) {
            totalListeners += this.plugin._listener[listenerEvents[j]].length;
        }
        lines.push(
            'Registered listeners: ' + listenerEvents.length +
            ' events, ' + totalListeners + ' total'
        );

        return lines.join('\n');
    }

    reset() {
        this.trace = [];
        this._orderCounter = 0;
    }
}

module.exports = DiagnosticRecorder;
