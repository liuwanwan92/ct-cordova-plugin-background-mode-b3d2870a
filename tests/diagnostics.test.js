'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const { evaluate, MATCHERS } = require('./evaluator');

const RULES_PATH = path.join(__dirname, 'rules.json');
const FIXTURES_PATH = path.join(__dirname, 'fixtures', 'snapshots.json');
const JAVA_CLASSIFIER_PATH = path.join(__dirname, '..', 'src', 'android', 'DiagnosticsClassifier.java');

const rules = JSON.parse(fs.readFileSync(RULES_PATH, 'utf8'));
const fixtures = JSON.parse(fs.readFileSync(FIXTURES_PATH, 'utf8'));

const ALLOWED_MATCHERS = new Set(Object.keys(MATCHERS));

// ---------------------------------------------------------------------------
// 1. Verdict classification — the three lifecycle scenarios + silent + unknown
// ---------------------------------------------------------------------------
test('verdict cases classify to the expected rule and verdict', async (t) => {
  for (const c of fixtures.verdictCases) {
    await t.test(c.name, () => {
      const result = evaluate(rules.verdictRules, c.snapshot);
      assert.equal(result.id, c.expectRule, `rule mismatch for "${c.name}"`);
      assert.equal(result.verdict, c.expectVerdict, `verdict mismatch for "${c.name}"`);
    });
  }
});

// ---------------------------------------------------------------------------
// 2. Sound degradation classification (consistent conclusion + reason)
// ---------------------------------------------------------------------------
test('sound cases classify to the expected rule and sound verdict', async (t) => {
  for (const c of fixtures.soundCases) {
    await t.test(c.name, () => {
      const result = evaluate(rules.soundRules, c.snapshot);
      assert.equal(result.id, c.expectRule, `rule mismatch for "${c.name}"`);
      assert.equal(result.verdict, c.expectSound, `sound mismatch for "${c.name}"`);
    });
  }
});

// ---------------------------------------------------------------------------
// 3. Rule-table well-formedness (guards the single source of truth)
// ---------------------------------------------------------------------------
test('rule tables are well-formed and end with a catch-all', () => {
  for (const listName of ['verdictRules', 'soundRules']) {
    const list = rules[listName];
    assert.ok(Array.isArray(list) && list.length > 0, `${listName} must be a non-empty array`);

    const ids = new Set();
    list.forEach((rule, i) => {
      assert.ok(rule.id, `${listName}[${i}] missing id`);
      assert.ok(!ids.has(rule.id), `${listName} duplicate id ${rule.id}`);
      ids.add(rule.id);
      assert.ok(rule.verdict, `${rule.id} missing verdict`);
      assert.ok(rule.reason, `${rule.id} missing reason`);
      assert.ok(rule.when && typeof rule.when === 'object', `${rule.id} missing when`);
      for (const field of Object.keys(rule.when)) {
        assert.ok(ALLOWED_MATCHERS.has(rule.when[field]),
          `${rule.id} uses unknown matcher "${rule.when[field]}" (vocabulary must match Java)`);
      }
    });

    const last = list[list.length - 1];
    assert.equal(Object.keys(last.when).length, 0, `${listName} last rule must be a catch-all (empty when)`);
  }
});

test('evaluator rejects an unknown matcher (interpreter guard)', () => {
  assert.throws(() => evaluate([{ id: 'bad', when: { x: 'nope' }, verdict: 'X', reason: 'y' }], {}),
    /Unknown matcher/);
});

// ---------------------------------------------------------------------------
// 4. Java<->data parity: the canonical RULES JSON embedded in the Java
//    classifier must be semantically identical to tests/rules.json (drift guard).
// ---------------------------------------------------------------------------
test('DiagnosticsClassifier.java embeds rules.json verbatim (parity)', () => {
  assert.ok(fs.existsSync(JAVA_CLASSIFIER_PATH),
    `Java classifier not found at ${JAVA_CLASSIFIER_PATH}`);
  const java = fs.readFileSync(JAVA_CLASSIFIER_PATH, 'utf8');

  const begin = 'CANONICAL_RULES_JSON_BEGIN';
  const end = 'CANONICAL_RULES_JSON_END';
  const start = java.indexOf(begin);
  const stop = java.indexOf(end);
  assert.ok(start !== -1 && stop !== -1 && stop > start,
    `Java classifier must contain a ${begin} ... ${end} block`);

  const embedded = java.slice(start + begin.length, stop).trim();
  let parsed;
  try {
    parsed = JSON.parse(embedded);
  } catch (e) {
    assert.fail(`Embedded RULES block is not valid JSON: ${e.message}`);
  }

  assert.deepStrictEqual(parsed, rules,
    'Embedded rules in DiagnosticsClassifier.java drifted from tests/rules.json');
});
