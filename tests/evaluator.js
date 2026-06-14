'use strict';

/*
 * Data-driven interpreter for the diagnostics decision tables in tests/rules.json.
 *
 * This is the single executable definition of the verdict/sound classification:
 * the same ordered, first-match-wins rules are mirrored (by hand, but guarded by a
 * parity test) in src/android/DiagnosticsClassifier.java. Keep the matcher vocabulary
 * below in lockstep with the Java matchers.
 *
 * Snapshot fields are tri-state: true / false / null, where null means "could not be
 * observed". null is NEVER treated as false.
 */

// Matcher vocabulary. MUST match DiagnosticsClassifier.java exactly.
const MATCHERS = {
  eqTrue:  (v) => v === true,
  eqFalse: (v) => v === false,
  notNull: (v) => v !== null && v !== undefined,
};

function fieldValue(snapshot, field) {
  const v = snapshot[field];
  return v === undefined ? null : v;
}

function ruleMatches(rule, snapshot) {
  const when = rule.when || {};
  for (const field of Object.keys(when)) {
    const matcherName = when[field];
    const matcher = MATCHERS[matcherName];
    if (!matcher) {
      throw new Error(`Unknown matcher "${matcherName}" for field "${field}" in rule "${rule.id}"`);
    }
    if (!matcher(fieldValue(snapshot, field))) {
      return false;
    }
  }
  return true; // empty `when` -> catch-all
}

/**
 * Returns the first matching rule {id, verdict, reason} for the snapshot.
 * Throws if no rule matches (every table must end with a catch-all `{}` rule).
 */
function evaluate(rules, snapshot) {
  for (const rule of rules) {
    if (ruleMatches(rule, snapshot)) {
      return { id: rule.id, verdict: rule.verdict, reason: rule.reason };
    }
  }
  throw new Error('No rule matched and no catch-all rule was present');
}

module.exports = { evaluate, ruleMatches, MATCHERS };
