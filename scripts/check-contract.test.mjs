// Run with: npm run scripts:test (node --test "scripts/*.test.mjs")
// The tests marked "with oasdiff" need `npm --prefix contracts ci` and are skipped without it;
// the `contract` CI job installs it and runs them.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { after, before, beforeEach, describe, test } from 'node:test';

import { ROOT_FILE, run, runOasdiff } from './check-contract.mjs';

const OASDIFF_INSTALLED = existsSync(
  fileURLToPath(new URL('../contracts/node_modules/@oasdiff/oasdiff/bin/oasdiff.js', import.meta.url)),
);
const WITH_OASDIFF = { skip: !OASDIFF_INSTALLED && 'oasdiff is not installed (npm --prefix contracts ci)' };

const MODULE_FILE = 'contracts/openapi/modules/things.yaml';
const root = (version) => `openapi: 3.1.1
info:
  title: fixture API
  version: ${version}
paths:
  /api/v1/things:
    $ref: './modules/things.yaml#/paths/~1api~1v1~1things'
`;
const thingsModule = ({ required = '[id, name]', extra = '' } = {}) => `openapi: 3.1.1
info:
  title: fixture things module
  version: 0.1.0
paths:
  /api/v1/things:
    get:
      operationId: listThings
      summary: List things
      responses:
        '200':
          description: The things.
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Thing'
components:
  schemas:
    Thing:
      type: object
      required: ${required}
      properties:
        id:
          type: string
        name:
          type: string${extra}
`;

describe('run, against a temporary git repository', () => {
  let repo;
  const git = (...args) => execFileSync('git', args, { cwd: repo, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
  const write = (path, content) => {
    mkdirSync(dirname(join(repo, path)), { recursive: true });
    writeFileSync(join(repo, path), content);
  };
  const runIn = (args, oasdiff = runOasdiff) => {
    const output = [];
    const collect = (line) => output.push(line);
    const code = run({ args, env: {}, cwd: repo, oasdiff, log: collect, error: collect });
    return { code, output: output.join('\n') };
  };
  const fakeOasdiff = (result, calls = []) => (args, options) => {
    calls.push({ args, options });
    return result;
  };

  before(() => {
    repo = mkdtempSync(join(tmpdir(), 'check-contract-'));
    git('init', '-q', '-b', 'main');
    git('config', 'user.email', 'ci@example.invalid');
    git('config', 'user.name', 'CI test');
    git('config', 'commit.gpgsign', 'false');
    write('README.md', 'Before the contract existed.\n');
    git('add', '-A');
    git('commit', '-q', '-m', 'no contract yet');
    git('branch', 'before-contract');
    write(ROOT_FILE, root('0.1.0'));
    write(MODULE_FILE, thingsModule());
    git('add', '-A');
    git('commit', '-q', '-m', 'contract');
    git('update-ref', 'refs/remotes/origin/main', 'HEAD');
  });

  beforeEach(() => {
    // Each test starts from the base contract in the working tree.
    git('checkout', '-q', '--force', 'main');
  });

  after(() => rmSync(repo, { recursive: true, force: true }));

  test('passes the base contract and the working tree to oasdiff, failing only on a missing version bump', () => {
    const calls = [];
    let exported;
    const oasdiff = (args, options) => {
      calls.push({ args, options });
      // The base copy keeps the folder layout, so the root file's module references resolve.
      exported = readFileSync(join(dirname(args[1]), 'modules', 'things.yaml'), 'utf8');
      return { status: 0, stdout: 'No changes detected\n', stderr: '' };
    };
    const { code, output } = runIn([], oasdiff);
    assert.equal(code, 0, output);
    assert.equal(calls.length, 1);
    const [command, base, head, ...flags] = calls[0].args;
    assert.equal(command, 'breaking');
    assert.notEqual(base, join(repo, ROOT_FILE));
    assert.equal(head, join(repo, ROOT_FILE));
    assert.deepEqual(flags, ['--fail-on', 'MISSING-VERSION-BUMP', '--color', 'never']);
    assert.equal(exported, thingsModule());
    assert.match(output, /OK compared with origin\/main/);
    assert.equal(existsSync(dirname(dirname(dirname(base)))), false, 'the temporary base copy is removed');
  });

  test('compares with the merge base, not with later commits on the base ref', () => {
    git('switch', '-q', '-c', 'feature', 'main');
    git('switch', '-q', 'main');
    write(MODULE_FILE, thingsModule({ extra: '\n        colour:\n          type: string' }));
    git('commit', '-q', '-am', 'main moves on');
    git('update-ref', 'refs/remotes/origin/main', 'HEAD');
    git('switch', '-q', 'feature');
    let exported;
    const oasdiff = (args) => {
      exported = readFileSync(join(dirname(args[1]), 'modules', 'things.yaml'), 'utf8');
      return { status: 0, stdout: '', stderr: '' };
    };
    assert.equal(runIn(['origin/main'], oasdiff).code, 0);
    assert.equal(exported, thingsModule());
    git('switch', '-q', 'main');
    git('reset', '-q', '--hard', 'HEAD~1');
    git('update-ref', 'refs/remotes/origin/main', 'HEAD');
    git('branch', '-q', '-D', 'feature');
  });

  test('exits 0 without running oasdiff when the base has no contract yet', () => {
    const calls = [];
    const { code, output } = runIn(['before-contract'], fakeOasdiff({ status: 1 }, calls));
    assert.equal(code, 0, output);
    assert.equal(calls.length, 0);
    assert.match(output, /has no contracts\/openapi\/openapi\.yaml yet/);
  });

  test('exits 1 and explains the version rule when oasdiff reports a missing version bump', () => {
    const { code, output } = runIn([], fakeOasdiff({ status: 1, stdout: '1 changes: 1 error\n', stderr: '' }));
    assert.equal(code, 1, output);
    assert.match(output, /breaking changes compared with origin\/main/);
    assert.match(output, /raise the major version \(the minor version while it is 0\.x\)/);
  });

  test('exits 2 when oasdiff cannot load a contract', () => {
    const { code, output } = runIn([], fakeOasdiff({ status: 102, stdout: '', stderr: 'Error: failed to load' }));
    assert.equal(code, 2, output);
    assert.match(output, /could not compare the contracts \(exit 102\)/);
  });

  test('exits 2 when oasdiff is not installed', () => {
    const { code, output } = runIn([], fakeOasdiff({ status: null, error: new Error('oasdiff is not installed') }));
    assert.equal(code, 2, output);
    assert.match(output, /oasdiff is not installed/);
  });

  test('exits 2 when the base ref does not exist', () => {
    const { code, output } = runIn(['origin/does-not-exist'], fakeOasdiff({ status: 0 }));
    assert.equal(code, 2, output);
    assert.match(output, /cannot compare with base ref "origin\/does-not-exist"/);
  });

  describe('with oasdiff', WITH_OASDIFF, () => {
    test('passes an unchanged contract', () => {
      const { code, output } = runIn([]);
      assert.equal(code, 0, output);
    });

    test('passes a backwards-compatible change without a version bump', () => {
      write(MODULE_FILE, thingsModule({ extra: '\n        colour:\n          type: string' }));
      const { code, output } = runIn([]);
      assert.equal(code, 0, output);
    });

    test('fails a breaking change without a version bump', () => {
      write(MODULE_FILE, thingsModule({ required: '[id]' }));
      const { code, output } = runIn([]);
      assert.equal(code, 1, output);
      assert.match(output, /response-property-became-optional/);
      assert.match(output, /`name` became optional/);
    });

    test('fails a breaking change with only a patch bump', () => {
      write(MODULE_FILE, thingsModule({ required: '[id]' }));
      write(ROOT_FILE, root('0.1.1'));
      assert.equal(runIn([]).code, 1);
    });

    test('passes a breaking change with a minor bump while the major version is 0', () => {
      write(MODULE_FILE, thingsModule({ required: '[id]' }));
      write(ROOT_FILE, root('0.2.0'));
      const { code, output } = runIn([]);
      assert.equal(code, 0, output);
      assert.match(output, /response-property-became-optional/);
    });

    test('fails a removed operation without a version bump', () => {
      write(ROOT_FILE, root('0.1.0').replace(/paths:[\s\S]*/, 'paths: {}\n'));
      const { code, output } = runIn([]);
      assert.equal(code, 1, output);
      assert.match(output, /api-path-removed-without-deprecation/);
    });
  });
});
