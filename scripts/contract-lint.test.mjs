// Run with: node --test scripts/contract-lint.test.mjs (the `contract` CI job runs it).
// Checks the contract lint (contracts/redocly.yaml) with the settings the contract uses: examples
// that do not match their schema are rejected, and so is an `x-implementation` marker with another
// value than `planned` or on a path item. Needs `npm --prefix contracts ci`; skipped without it.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { after, before, describe, test } from 'node:test';

const REDOCLY = fileURLToPath(new URL('../contracts/node_modules/@redocly/cli/bin/cli.js', import.meta.url));
const CONFIG = fileURLToPath(new URL('../contracts/redocly.yaml', import.meta.url));
const WITH_REDOCLY = { skip: !existsSync(REDOCLY) && 'Redocly is not installed (npm --prefix contracts ci)' };

/** A one-operation contract whose 200 response has `schema` and `example`, both as YAML text. */
const contract = (schema, example) => `openapi: 3.1.1
info:
  title: lint fixture
  version: 0.1.0
  license:
    name: fixture
servers:
  - url: http://localhost:8080
tags:
  - name: fixture
paths:
  /fixture/things:
    get:
      operationId: getThing
      summary: Get a thing
      tags: [fixture]
      security: []
      responses:
        '200':
          description: The thing.
          content:
            application/json:
              schema:
${indent(schema, 16)}
              example:
${indent(example, 16)}
        '404':
          description: Not found.
          content:
            application/problem+json:
              schema:
                type: object
                properties:
                  title:
                    type: string
                  status:
                    type: integer
`;

const indent = (text, spaces) => text.trim().split('\n').map((line) => ' '.repeat(spaces) + line).join('\n');

/** Lints `text` as `<folder>/<name>.yaml` and returns Redocly's problems (it fails if Redocly crashes). */
const lint = (folder, name, text) => {
  const file = join(folder, `${name}.yaml`);
  writeFileSync(file, text);
  const result = spawnSync(process.execPath, [REDOCLY, 'lint', file, '--config', CONFIG, '--format', 'json'], {
    encoding: 'utf8',
    env: { ...process.env, NO_COLOR: '1', REDOCLY_TELEMETRY: 'off' },
  });
  const start = result.stdout.indexOf('{');
  assert.ok(start >= 0, `no JSON output from redocly lint: ${result.stdout}${result.stderr}`);
  return JSON.parse(result.stdout.slice(start)).problems;
};

describe('contract lint: no-invalid-media-type-examples', WITH_REDOCLY, () => {
  let folder;
  before(() => {
    folder = mkdtempSync(join(tmpdir(), 'contract-lint-'));
  });
  after(() => rmSync(folder, { recursive: true, force: true }));

  /** The messages of the example rule for a fixture contract. */
  const exampleProblems = (name, schema, example) =>
    lint(folder, name, contract(schema, example))
      .filter((problem) => problem.ruleId === 'no-invalid-media-type-examples')
      .map((problem) => `${problem.severity}: ${problem.message}`);

  const THING = `
type: object
required: [id]
additionalProperties: false
properties:
  id:
    type: string
  size:
    type: integer
`;

  test('accepts an example that matches its schema', () => {
    assert.deepEqual(exampleProblems('valid', THING, 'id: a\nsize: 2'), []);
  });

  test('rejects an unknown property where the schema has additionalProperties: false', () => {
    const problems = exampleProblems('unknown-property', THING, 'id: a\ncolour: blue');
    assert.equal(problems.length, 1, problems.join('\n'));
    assert.match(problems[0], /^error: .*must NOT have additional properties.*colour/);
  });

  test('rejects a property of the wrong type', () => {
    const problems = exampleProblems('wrong-type', THING, "id: a\nsize: 'two'");
    assert.equal(problems.length, 1, problems.join('\n'));
    assert.match(problems[0], /^error: .*size.*must be integer/);
  });

  test('rejects a missing required property', () => {
    const problems = exampleProblems('missing-required', THING, 'size: 2');
    assert.equal(problems.length, 1, problems.join('\n'));
    assert.match(problems[0], /^error: .*must have required property 'id'/);
  });

  test('accepts properties allowed by an if/then branch, as a JSON Schema 2020-12 validator does', () => {
    // The shape of contracts/forms/form-definition.schema.json: properties declared at the top,
    // then constrained per type in allOf/if/then. With allowAdditionalProperties: false, Redocly
    // added unevaluatedProperties: false to the `then` and rejected `id` and `type`.
    const question = `
type: object
required: [id, type]
additionalProperties: false
properties:
  id:
    type: string
  type:
    type: string
    enum: [number, boolean]
  unit:
    type: string
allOf:
  - if:
      properties:
        type:
          const: number
    then:
      required: [unit]
      properties:
        unit:
          minLength: 1
`;
    assert.deepEqual(exampleProblems('if-then', question, 'id: bedrooms\ntype: number\nunit: room'), []);
    const missingUnit = exampleProblems('if-then-missing', question, 'id: bedrooms\ntype: number');
    assert.ok(missingUnit.some((problem) => /^error: .*required property 'unit'/.test(problem)), missingUnit.join('\n'));
  });
});

describe('contract lint: x-implementation', WITH_REDOCLY, () => {
  let folder;
  before(() => {
    folder = mkdtempSync(join(tmpdir(), 'contract-lint-'));
  });
  after(() => rmSync(folder, { recursive: true, force: true }));

  const RULES = ['rule/x-implementation-is-planned', 'rule/x-implementation-on-operations-only'];
  /** The fixture contract with `marker` (YAML lines) on its path item and/or its operation. */
  const marked = ({ pathItem = '', operation = '' }) =>
    contract('type: object', '{}')
      .replace('  /fixture/things:\n', `  /fixture/things:\n${pathItem}`)
      .replace('      security: []\n', `      security: []\n${operation}`);
  const markerProblems = (name, markers) =>
    lint(folder, name, marked(markers))
      .filter((problem) => RULES.includes(problem.ruleId))
      .map((problem) => `${problem.ruleId}: ${problem.message}`);

  test('accepts x-implementation: planned on an operation', () => {
    assert.deepEqual(markerProblems('planned', { operation: '      x-implementation: planned\n' }), []);
  });

  for (const [name, value] of [['other-word', 'done'], ['trailing-space', "'planned '"], ['boolean', 'true'], ['number', '1']]) {
    test(`rejects x-implementation: ${value} with the rule's message, not a crash`, () => {
      const problems = markerProblems(`value-${name}`, { operation: `      x-implementation: ${value}\n` });
      assert.equal(problems.length, 1, problems.join('\n'));
      assert.match(problems[0], /^rule\/x-implementation-is-planned: `x-implementation` has one value, `planned`/);
    });
  }

  test('rejects x-implementation on a path item', () => {
    const problems = markerProblems('path-item', { pathItem: '    x-implementation: planned\n' });
    assert.equal(problems.length, 1, problems.join('\n'));
    assert.match(problems[0], /^rule\/x-implementation-on-operations-only: Mark each operation/);
  });
});
