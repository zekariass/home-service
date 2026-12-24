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

import { DEPRECATION_DAYS, ROOT_FILE, removePlannedOperations, run, runOasdiff } from './check-contract.mjs';

const OASDIFF_INSTALLED = existsSync(
  fileURLToPath(new URL('../contracts/node_modules/@oasdiff/oasdiff/bin/oasdiff.js', import.meta.url)),
);
const WITH_OASDIFF = { skip: !OASDIFF_INSTALLED && 'oasdiff is not installed (npm --prefix contracts ci)' };

const MODULE_FILE = 'contracts/openapi/modules/things.yaml';
/** The UTC date `days` from today, as an x-sunset value. */
const daysFromNow = (days) => new Date(Date.now() + days * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
const root = (version) => `openapi: 3.1.1
info:
  title: fixture API
  version: ${version}
paths:
  /api/v1/things:
    $ref: './modules/things.yaml#/paths/~1api~1v1~1things'
`;
const thingsModule = ({ required = '[id, name]', extra = '', operationId = 'listThings', operation = '' } = {}) => `openapi: 3.1.1
info:
  title: fixture things module
  version: 0.1.0
paths:
  /api/v1/things:
    get:
      operationId: ${operationId}
      summary: List things${operation}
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

describe('removePlannedOperations', WITH_OASDIFF, () => {
  let folder;
  before(() => {
    folder = mkdtempSync(join(tmpdir(), 'planned-operations-'));
  });
  after(() => rmSync(folder, { recursive: true, force: true }));

  test('removes only operations marked x-implementation: planned, keeping the rest of the file', () => {
    const file = 'contracts/openapi/modules/things.yaml';
    mkdirSync(dirname(join(folder, file)), { recursive: true });
    writeFileSync(join(folder, file), `# Kept comment
paths:
  /things:
    parameters:
      - name: q
        in: query
    get:
      operationId: listThings
      x-implementation: planned
    post:
      operationId: createThing
  /things/{id}:
    delete:
      operationId: deleteThing
      x-implementation: planned
    put:
      operationId: replaceThing
      x-implementation: something-else
`);
    writeFileSync(join(folder, 'contracts/openapi/notes.txt'), 'x-implementation: planned');
    // Only the contract's own YAML files are read, not, for example, contracts/forms/.
    mkdirSync(join(folder, 'contracts/forms'), { recursive: true });
    writeFileSync(join(folder, 'contracts/forms/other.yaml'), 'paths:\n  /x:\n    get:\n      x-implementation: planned\n');
    const removed = removePlannedOperations(folder, [file, 'contracts/openapi/notes.txt', 'contracts/forms/other.yaml']);
    assert.deepEqual(removed, [`GET /things (${file})`, `DELETE /things/{id} (${file})`]);
    const text = readFileSync(join(folder, file), 'utf8');
    assert.match(text, /^# Kept comment/);
    assert.match(text, /operationId: createThing/);
    assert.match(text, /name: q/);
    assert.match(text, /operationId: replaceThing/, 'only the value planned marks an operation; the lint rejects others');
    assert.doesNotMatch(text, /listThings|deleteThing/);
  });

  test('does not parse a file without the marker', () => {
    writeFileSync(join(folder, 'contracts/openapi/plain.yaml'), 'paths: {}\n');
    const yaml = () => assert.fail('parsed a file without the marker');
    assert.deepEqual(removePlannedOperations(folder, ['contracts/openapi/plain.yaml'], yaml), []);
  });
});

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
    let copied;
    const oasdiff = (args, options) => {
      calls.push({ args, options });
      // The base copy keeps the folder layout, so the root file's module references resolve.
      exported = readFileSync(join(dirname(args[1]), 'modules', 'things.yaml'), 'utf8');
      copied = readFileSync(join(dirname(args[2]), 'modules', 'things.yaml'), 'utf8');
      return { status: 0, stdout: 'No changes detected\n', stderr: '' };
    };
    const { code, output } = runIn([], oasdiff);
    assert.equal(code, 0, output);
    assert.equal(calls.length, 1);
    const [command, base, head, ...flags] = calls[0].args;
    assert.equal(command, 'breaking');
    assert.notEqual(base, join(repo, ROOT_FILE));
    // The working tree's contract is compared from a copy, from which planned operations are removed.
    assert.notEqual(head, join(repo, ROOT_FILE));
    assert.equal(copied, thingsModule());
    const flag = (name) => flags[flags.indexOf(name) + 1];
    assert.equal(flag('--fail-on'), 'MISSING-VERSION-BUMP');
    assert.equal(flag('--deprecation-days-stable'), String(DEPRECATION_DAYS.stable));
    assert.equal(flag('--deprecation-days-beta'), String(DEPRECATION_DAYS.beta));
    assert.match(readFileSync(flag('--severity-levels'), 'utf8'), /^api-operation-id-removed ERR$/m);
    assert.equal(exported, thingsModule());
    assert.match(output, /OK compared with origin\/main/);
    assert.equal(existsSync(dirname(dirname(dirname(base)))), false, 'the temporary base copy is removed');
    assert.equal(existsSync(dirname(dirname(dirname(head)))), false, 'the temporary working-tree copy is removed');
  });

  test('compares with the merge base, not with later commits on the base ref', () => {
    const start = git('rev-parse', 'HEAD').trim();
    git('switch', '-q', '-c', 'feature', 'main');
    try {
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
    } finally {
      git('switch', '-q', '--force', 'main');
      git('reset', '-q', '--hard', start);
      git('update-ref', 'refs/remotes/origin/main', start);
      git('branch', '-q', '-D', 'feature');
    }
  });

  test('exits 0 without running oasdiff when the base has no contract yet', () => {
    const calls = [];
    const { code, output } = runIn(['before-contract'], fakeOasdiff({ status: 1 }, calls));
    assert.equal(code, 0, output);
    assert.equal(calls.length, 0);
    assert.match(output, /has no contracts\/openapi\/openapi\.yaml yet/);
  });

  test('exits 1 and explains the version rule when oasdiff reports a missing version bump', () => {
    const stdout = '1 changes: 1 error\nversioning policy: violated. info.version is still 0.1.0.\n';
    const { code, output } = runIn([], fakeOasdiff({ status: 1, stdout, stderr: '' }));
    assert.equal(code, 1, output);
    assert.match(output, /breaking changes compared with origin\/main/);
    assert.match(output, /raise the major version \(the minor version while it is 0\.x\)/);
  });

  test('exits 2, not 1, when oasdiff fails without a versioning verdict', () => {
    const { code, output } = runIn([], fakeOasdiff({ status: 1, stdout: '', stderr: 'oasdiff: no binary' }));
    assert.equal(code, 2, output);
    assert.match(output, /could not compare the contracts \(exit 1\)/);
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

  test('exits 2 when a contract has planned operations and the yaml package is missing', () => {
    write(MODULE_FILE, thingsModule({ operation: '\n      x-implementation: planned' }));
    const calls = [];
    const output = [];
    const code = run({
      args: [], env: {}, cwd: repo, oasdiff: fakeOasdiff({ status: 0 }, calls),
      yaml: () => { throw new Error('the yaml package is not installed'); },
      log: (line) => output.push(line), error: (line) => output.push(line),
    });
    assert.equal(code, 2, output.join('\n'));
    assert.equal(calls.length, 0);
    assert.match(output.join('\n'), /cannot read the planned operations: the yaml package is not installed/);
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

    test('resolves references to JSON Schemas outside contracts/openapi/ in both contracts', () => {
      const schema = 'contracts/forms/thing.schema.json';
      const withSchema = (required) => thingsModule({ extra: "\n        details:\n          $ref: '../../forms/thing.schema.json#'" })
        .replace('required: [id, name]', `required: ${required}`);
      git('switch', '-q', '-c', 'external', 'main');
      try {
        write(schema, '{ "type": "object", "properties": { "size": { "type": "integer" } } }\n');
        write(MODULE_FILE, withSchema('[id, name, details]'));
        git('add', '-A');
        git('commit', '-q', '-m', 'refer to an external schema');
        let result = runIn(['external']);
        assert.equal(result.code, 0, result.output);
        write(MODULE_FILE, withSchema('[id, name]'));
        result = runIn(['external']);
        assert.equal(result.code, 1, result.output);
        assert.match(result.output, /`details` became optional/);
      } finally {
        git('switch', '-q', '--force', 'main');
        git('branch', '-q', '-D', 'external');
      }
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

    test('fails a changed operationId without a version bump, because generated clients use it', () => {
      write(MODULE_FILE, thingsModule({ operationId: 'findThings' }));
      const { code, output } = runIn([]);
      assert.equal(code, 1, output);
      assert.match(output, /api-operation-id-removed/);
    });

    test('fails a deprecation without a sunset date, or with one inside the deprecation window', () => {
      write(MODULE_FILE, thingsModule({ operation: '\n      deprecated: true' }));
      let result = runIn([]);
      assert.equal(result.code, 1, result.output);
      assert.match(result.output, /api-deprecated-sunset-missing/);

      write(MODULE_FILE, thingsModule({ operation: `\n      deprecated: true\n      x-sunset: '${daysFromNow(DEPRECATION_DAYS.stable - 10)}'` }));
      result = runIn([]);
      assert.equal(result.code, 1, result.output);
      assert.match(result.output, /api-sunset-date-too-small/);
    });

    test('passes a deprecation with a sunset date beyond the window', () => {
      write(MODULE_FILE, thingsModule({ operation: `\n      deprecated: true\n      x-sunset: '${daysFromNow(DEPRECATION_DAYS.stable + 10)}'` }));
      const { code, output } = runIn([]);
      assert.equal(code, 0, output);
    });

    describe('planned operations (x-implementation: planned)', () => {
      const PLANNED = '\n      x-implementation: planned';
      /** Runs `change` on a branch whose base contract marks listThings as planned. */
      const fromPlannedBase = (change) => {
        git('switch', '-q', '-c', 'planned', 'main');
        try {
          write(MODULE_FILE, thingsModule({ operation: PLANNED }));
          git('commit', '-q', '-am', 'plan the operation');
          change();
          return runIn(['planned']);
        } finally {
          git('switch', '-q', '--force', 'main');
          git('branch', '-q', '-D', 'planned');
        }
      };

      test('passes a change to a planned operation that would break an implemented one', () => {
        const result = fromPlannedBase(() => write(MODULE_FILE, thingsModule({ required: '[id]', operationId: 'findThings', operation: PLANNED })));
        assert.equal(result.code, 0, result.output);
        assert.doesNotMatch(result.output, /response-property-became-optional|api-operation-id-removed/);
      });

      test('passes removing a planned operation, because nothing implements it', () => {
        const result = fromPlannedBase(() => write(ROOT_FILE, root('0.1.0').replace(/paths:[\s\S]*/, 'paths: {}\n')));
        assert.equal(result.code, 0, result.output);
      });

      test('passes removing the marker once the operation is implemented', () => {
        const result = fromPlannedBase(() => write(MODULE_FILE, thingsModule()));
        assert.equal(result.code, 0, result.output);
      });

      test('compares an operation whose marker an earlier commit removed, as an implemented one', () => {
        const result = fromPlannedBase(() => {
          write(MODULE_FILE, thingsModule());
          git('commit', '-q', '-am', 'implement the operation');
          write(MODULE_FILE, thingsModule({ required: '[id]' }));
        });
        assert.equal(result.code, 1, result.output);
        assert.match(result.output, /response-property-became-optional/);
      });

      /** Runs `change` on a branch whose base contract has `module` (and `rootFile`) committed. */
      const fromBase = (module, rootFile, change) => {
        git('switch', '-q', '-c', 'shared', 'main');
        try {
          write(MODULE_FILE, module);
          write(ROOT_FILE, rootFile);
          git('commit', '-q', '-am', 'the base contract');
          change();
          return runIn(['shared']);
        } finally {
          git('switch', '-q', '--force', 'main');
          git('branch', '-q', '-D', 'shared');
        }
      };

      test('fails a change to a schema that an implemented operation uses, though a planned one uses it too', () => {
        const getThing = `
  /api/v1/things/{id}:
    get:
      operationId: getThing
      summary: Get a thing${PLANNED}
      parameters:
        - name: id
          in: path
          required: true
          schema:
            type: string
      responses:
        '200':
          description: The thing.
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Thing'
components:`;
        const module = (required) => thingsModule({ required }).replace('\ncomponents:', getThing);
        const rootFile = `${root('0.1.0')}  /api/v1/things/{id}:
    $ref: './modules/things.yaml#/paths/~1api~1v1~1things~1%7Bid%7D'
`;
        const result = fromBase(module('[id, name]'), rootFile, () => write(MODULE_FILE, module('[id]')));
        assert.equal(result.code, 1, result.output);
        assert.match(result.output, /response-property-became-optional/);
        assert.match(result.output, /GET \/api\/v1\/things\b(?!\/)/);
      });

      test('fails a required path-level parameter added to a path whose other operation is implemented', () => {
        const deleteThings = `
    delete:
      operationId: deleteThings
      summary: Delete all things
      responses:
        '204':
          description: Deleted.
components:`;
        const module = (parameters) => thingsModule({ operation: PLANNED })
          .replace('    get:\n', `${parameters}    get:\n`)
          .replace('\ncomponents:', deleteThings);
        const required = `    parameters:
      - name: scope
        in: query
        required: true
        schema:
          type: string
`;
        const result = fromBase(module(''), root('0.1.0'), () => write(MODULE_FILE, module(required)));
        assert.equal(result.code, 1, result.output);
        assert.match(result.output, /new-required-request-(default-)?parameter/);
        assert.match(result.output, /DELETE \/api\/v1\/things/);
      });

      test('fails marking an implemented operation as planned, which removes it, without a version bump', () => {
        write(MODULE_FILE, thingsModule({ operation: PLANNED }));
        const { code, output } = runIn([]);
        assert.equal(code, 1, output);
        assert.match(output, /api-path-removed-without-deprecation|api-removed-without-deprecation/);
      });
    });

    test('fails removing a deprecated operation before its sunset date, and passes it after', () => {
      for (const [sunset, expected] of [[daysFromNow(DEPRECATION_DAYS.stable + 10), 1], ['2020-01-01', 0]]) {
        git('switch', '-q', '-c', 'deprecated', 'main');
        try {
          write(MODULE_FILE, thingsModule({ operation: `\n      deprecated: true\n      x-sunset: '${sunset}'` }));
          git('commit', '-q', '-am', 'deprecate');
          write(ROOT_FILE, root('0.1.0').replace(/paths:[\s\S]*/, 'paths: {}\n'));
          const { code, output } = runIn(['deprecated']);
          assert.equal(code, expected, output);
        } finally {
          git('switch', '-q', '--force', 'main');
          git('branch', '-q', '-D', 'deprecated');
        }
      }
    });
  });
});
