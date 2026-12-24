// Run with: node --test scripts/generate-api-client.test.mjs (the `contract` CI job runs it).
// The tests that generate need the contract tooling (`npm --prefix contracts ci`) and are skipped
// without it.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { after, before, describe, test } from 'node:test';

import { GenerationError, HEADER, dropHoistedDefs, generate, isCurrent, toolingInstalled } from './generate-api-client.mjs';

const SCRIPT = fileURLToPath(new URL('./generate-api-client.mjs', import.meta.url));
const WITH_TOOLING = { skip: !toolingInstalled() && 'The contract tooling is not installed (npm --prefix contracts ci)' };

describe('dropHoistedDefs', () => {
  test('removes the $defs of a component schema whose definitions were hoisted', () => {
    const document = {
      components: {
        schemas: {
          Thing: { type: 'object', properties: { part: { $ref: '#/components/schemas/Part' } }, $defs: { Part: {} } },
          Part: { type: 'string' },
        },
      },
    };
    dropHoistedDefs(document);
    assert.equal(Object.hasOwn(document.components.schemas.Thing, '$defs'), false);
    assert.deepEqual(document.components.schemas.Part, { type: 'string' });
  });

  test('refuses a reference that still points into a $defs', () => {
    const document = {
      components: {
        schemas: {
          Thing: { properties: { part: { $ref: '#/components/schemas/Thing/$defs/Part' } }, $defs: { Part: {} } },
        },
      },
    };
    assert.throws(() => dropHoistedDefs(document), GenerationError);
  });
});

describe('isCurrent', () => {
  let dir;
  before(() => {
    dir = mkdtempSync(join(tmpdir(), 'api-client-test-'));
  });
  after(() => rmSync(dir, { recursive: true, force: true }));

  test('ignores CRLF line endings, as git writes them on Windows', () => {
    const file = join(dir, 'crlf.ts');
    writeFileSync(file, 'export type A = 1;\r\nexport type B = 2;\r\n');
    assert.equal(isCurrent(file, 'export type A = 1;\nexport type B = 2;\n'), true);
  });

  test('reports a changed or missing file', () => {
    const file = join(dir, 'stale.ts');
    writeFileSync(file, 'export type A = 1;\n');
    assert.equal(isCurrent(file, 'export type A = 2;\n'), false);
    assert.equal(isCurrent(join(dir, 'missing.ts'), 'export type A = 1;\n'), false);
  });
});

describe('generation', WITH_TOOLING, () => {
  let dir;
  let contract;
  before(() => {
    // A contract whose response refers to a JSON Schema outside openapi/, with $defs, like
    // contracts/openapi/modules/catalogue.yaml and contracts/forms/form-definition.schema.json.
    dir = mkdtempSync(join(tmpdir(), 'api-client-test-'));
    mkdirSync(join(dir, 'openapi'));
    mkdirSync(join(dir, 'forms'));
    writeFileSync(
      join(dir, 'forms', 'thing.schema.json'),
      JSON.stringify({
        $schema: 'https://json-schema.org/draft/2020-12/schema',
        type: 'object',
        required: ['parts'],
        properties: { parts: { type: 'array', items: { $ref: '#/$defs/Part' } } },
        $defs: { Part: { type: 'object', required: ['code'], properties: { code: { type: 'string' } } } },
      }),
    );
    contract = join(dir, 'openapi', 'openapi.yaml');
    writeFileSync(
      contract,
      `openapi: 3.1.1
info:
  title: generator fixture
  version: 0.1.0
paths:
  /things:
    get:
      operationId: getThing
      summary: Get a thing
      responses:
        '200':
          description: The thing.
          content:
            application/json:
              schema:
                $ref: '../forms/thing.schema.json#'
`,
    );
  });
  after(() => rmSync(dir, { recursive: true, force: true }));

  test('generates the types of an external JSON Schema without a $defs property', async () => {
    const source = await generate(contract);
    assert.ok(source.startsWith(HEADER));
    assert.match(source, /getThing: \{/);
    assert.match(source, /parts: components\["schemas"\]\["Part"\]\[\];/);
    assert.match(source, /Part: \{\s+code: string;/);
    assert.doesNotMatch(source, /\$defs: \{/);
    assert.doesNotMatch(source, /\r/);
  });

  test('is reproducible', async () => {
    assert.equal(await generate(contract), await generate(contract));
  });

  test('--check passes on a current file and fails on a stale one', () => {
    const out = join(dir, 'generated', 'openapi.ts');
    const run = (...args) => spawnSync(process.execPath, [SCRIPT, '--contract', contract, '--out', out, ...args], { encoding: 'utf8' });

    assert.equal(run('--check').status, 1, 'missing file');
    assert.equal(run().status, 0);
    assert.equal(run('--check').status, 0, 'freshly generated');

    writeFileSync(out, readFileSync(out, 'utf8').replace('code: string;', 'code: number;'));
    const stale = run('--check');
    assert.equal(stale.status, 1);
    assert.match(stale.stderr, /out of date with the contract/);
  });

  test('exits 2 when the contract does not bundle', () => {
    const result = spawnSync(process.execPath, [SCRIPT, '--contract', join(dir, 'missing.yaml'), '--out', join(dir, 'x.ts')], {
      encoding: 'utf8',
    });
    assert.equal(result.status, 2);
  });
});
