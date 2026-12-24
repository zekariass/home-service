#!/usr/bin/env node
// Checks the OpenAPI contract for breaking changes against a base ref (Plan P0.06, §1.4).
//
//   node scripts/check-contract.mjs [base-ref]
//
// The base ref comes from the first argument, else CONTRACT_BASE_REF, else origin/main.
// It compares contracts/openapi/ in the working tree with the same folder at the merge base of
// the base ref and HEAD (what this branch started from), using oasdiff (contracts/package.json).
// It fails when the contract has a breaking change for clients (oasdiff's ERR level, for example
// a removed operation or response property, a new required request parameter, or a property that
// became optional in a response) and info.version in contracts/openapi/openapi.yaml was not
// raised accordingly: the major version, or the minor version while the major version is 0
// (semantic versioning). Non-breaking changes need no version change.
// Two more rules count as breaking:
//   - A changed operationId (contracts/oasdiff-severity-levels.txt raises oasdiff's
//     api-operation-id-removed to an error), because generated clients name their functions after it.
//   - Removing an operation, or deprecating it, without a sunset date at least the deprecation window
//     ahead (x-sunset on the operation; DEPRECATION_DAYS below). Removing an operation after its
//     sunset date is not breaking.
// Operations marked `x-implementation: planned` (README.md, "API contract") are left out on both
// sides, because no deployed API serves them and no released client calls them yet: changing or
// removing a planned operation is not breaking, removing the marker (the backend task implementing
// it) adds an operation, and marking an implemented operation as planned removes one, which is
// breaking. They are removed from copies of both contracts before oasdiff compares them; oasdiff's
// own --filter-extension is not enough, because it still reports a removed path whose operations
// were all planned.
// The contracts/ folder is copied out of git for the base, and out of the working tree for the
// working tree, into temporary folders, so the module files that the root file references, and
// the JSON Schemas outside contracts/openapi/ that modules refer to (contracts/forms/), resolve on
// every operating system.
// Exit codes: 0 fine, 1 breaking change without a version bump, 2 cannot compare (for example an
// unknown base ref, oasdiff not installed, or a contract that does not load).
import { execFileSync, spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import { dirname, join, relative, sep } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const CONTRACT_ROOT = 'contracts/openapi/';
/**
 * The folder exported from the base: the contract and the JSON Schemas outside it that it refers
 * to, such as contracts/forms/form-definition.schema.json.
 */
export const CONTRACTS = 'contracts/';
export const ROOT_FILE = `${CONTRACT_ROOT}openapi.yaml`;
export const DEFAULT_BASE_REF = 'origin/main';

/** The vendor extension that marks a contract operation as not implemented yet (README.md, "API contract"). */
export const PLANNED_EXTENSION = 'x-implementation';
export const PLANNED = 'planned';

const HTTP_METHODS = ['get', 'put', 'post', 'delete', 'options', 'head', 'patch', 'trace'];

// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/18): the minimum time between
// deprecating an operation and removing it is the owner's decision; mobile apps stay installed for
// months after a release. These values are ILLUSTRATIVE placeholders. Operations are stable unless
// they carry `x-stability-level: beta`.
export const DEPRECATION_DAYS = { stable: 90, beta: 30 };

const SEVERITY_LEVELS = fileURLToPath(new URL('../contracts/oasdiff-severity-levels.txt', import.meta.url));

const OASDIFF = fileURLToPath(new URL('../contracts/node_modules/@oasdiff/oasdiff/bin/oasdiff.js', import.meta.url));

/** Runs the oasdiff that `npm --prefix contracts ci` installed. Returns spawnSync's result. */
export function runOasdiff(args, { cwd }) {
  if (!existsSync(OASDIFF)) {
    return { status: null, error: new Error('oasdiff is not installed: run `npm --prefix contracts ci` first.') };
  }
  return spawnSync(process.execPath, [OASDIFF, ...args], { cwd, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
}

function git(args, cwd, encoding = 'utf8') {
  return execFileSync('git', args, { cwd, encoding, stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 64 * 1024 * 1024 });
}

/** Copies every file under contracts/ at `commit` into `target`, keeping the layout. */
export function exportContract(commit, cwd, target) {
  const files = git(['ls-tree', '-r', '--name-only', '-z', commit, '--', CONTRACTS], cwd).split('\0').filter(Boolean);
  for (const file of files) {
    const destination = join(target, file);
    mkdirSync(dirname(destination), { recursive: true });
    writeFileSync(destination, git(['show', `${commit}:${file}`], cwd, 'buffer'));
  }
  return files;
}

/** Every file under `folder`/`subfolder`, relative to `folder`, with forward slashes. */
function listFiles(folder, subfolder) {
  return readdirSync(join(folder, subfolder), { recursive: true, withFileTypes: true })
    .filter((entry) => entry.isFile())
    .map((entry) => relative(folder, join(entry.parentPath, entry.name)).split(sep).join('/'));
}

/** The `yaml` package that `npm --prefix contracts ci` installed. */
export function loadYaml() {
  const require = createRequire(new URL('../contracts/package.json', import.meta.url));
  try {
    return require('yaml');
  } catch {
    throw new Error('the yaml package is not installed: run `npm --prefix contracts ci` first.');
  }
}

/**
 * Removes every operation marked `x-implementation: planned` from the contract files under `folder`
 * (paths relative to it), in place, and returns the removed operations as "GET /path (file)".
 * A file without the marker is not parsed, so the yaml package is needed only when one has it.
 */
export function removePlannedOperations(folder, files, yaml = loadYaml) {
  const removed = [];
  for (const file of files) {
    if (!file.startsWith(CONTRACT_ROOT) || !/\.ya?ml$/.test(file)) continue;
    const path = join(folder, file);
    const text = readFileSync(path, 'utf8');
    if (!text.includes(PLANNED_EXTENSION)) continue;
    const YAML = yaml();
    const document = YAML.parseDocument(text);
    const paths = document.get('paths');
    if (!YAML.isMap(paths)) continue;
    for (const { key, value: item } of paths.items) {
      if (!YAML.isMap(item)) continue;
      for (const method of HTTP_METHODS) {
        const operation = item.get(method);
        if (YAML.isMap(operation) && operation.get(PLANNED_EXTENSION) === PLANNED) {
          item.delete(method);
          removed.push(`${method.toUpperCase()} ${YAML.isScalar(key) ? key.value : key} (${file})`);
        }
      }
    }
    writeFileSync(path, document.toString());
  }
  return removed;
}

/**
 * Runs the check in the git repository at `cwd` and returns the exit code.
 * The options default to the real process, so tests can pass their own.
 */
export function run({
  args = process.argv.slice(2),
  env = process.env,
  cwd = fileURLToPath(new URL('..', import.meta.url)),
  oasdiff = runOasdiff,
  yaml = loadYaml,
  log = console.log,
  error = console.error,
} = {}) {
  const baseRef = args[0] || env.CONTRACT_BASE_REF || DEFAULT_BASE_REF;
  if (!existsSync(join(cwd, ROOT_FILE))) {
    error(`check-contract: ${ROOT_FILE} does not exist in the working tree.`);
    return 2;
  }

  let mergeBase;
  try {
    git(['rev-parse', '--verify', '--quiet', `${baseRef}^{commit}`], cwd);
    mergeBase = git(['merge-base', baseRef, 'HEAD'], cwd).trim();
  } catch (failure) {
    const detail = failure.stderr?.toString().trim() || failure.message;
    error(`check-contract: cannot compare with base ref "${baseRef}". Fetch it first (CI needs fetch-depth: 0).`);
    if (detail) error(detail);
    return 2;
  }

  const workspace = mkdtempSync(join(tmpdir(), 'check-contract-'));
  try {
    const base = join(workspace, 'base');
    const head = join(workspace, 'head');
    const files = exportContract(mergeBase, cwd, base);
    if (!files.includes(ROOT_FILE)) {
      log(`check-contract: OK, ${baseRef} has no ${ROOT_FILE} yet, so nothing can break.`);
      return 0;
    }
    cpSync(join(cwd, CONTRACTS), join(head, CONTRACTS), {
      recursive: true,
      filter: (source) => !/[\\/](node_modules|dist)([\\/]|$)/.test(relative(cwd, source)),
    });

    let planned;
    try {
      planned = {
        base: removePlannedOperations(base, files, yaml),
        head: removePlannedOperations(head, listFiles(head, CONTRACT_ROOT), yaml),
      };
    } catch (failure) {
      error(`check-contract: cannot read the planned operations: ${failure.message}`);
      return 2;
    }
    if (planned.head.length > 0) {
      log(`check-contract: not compared, because they are planned (x-implementation: planned): ${planned.head.join(', ')}`);
    }

    const result = oasdiff(
      [
        'breaking', join(base, ROOT_FILE), join(head, ROOT_FILE),
        '--fail-on', 'MISSING-VERSION-BUMP',
        '--deprecation-days-stable', String(DEPRECATION_DAYS.stable),
        '--deprecation-days-beta', String(DEPRECATION_DAYS.beta),
        '--severity-levels', SEVERITY_LEVELS,
        '--color', 'never',
      ],
      { cwd },
    );
    if (result.stdout) log(result.stdout.trimEnd());
    if (result.stderr) error(result.stderr.trimEnd());

    if (result.status === 0) {
      log(`check-contract: OK compared with ${baseRef}. Breaking changes listed above, if any, come with a version bump.`);
      return 0;
    }
    // oasdiff also exits 1 for other failures; only its versioning verdict means a missing bump.
    if (result.status === 1 && /versioning policy: violated/.test(`${result.stdout ?? ''}${result.stderr ?? ''}`)) {
      error(
        `check-contract: the contract has breaking changes compared with ${baseRef} (listed above) and ` +
          `info.version in ${ROOT_FILE} was not raised. Make the change backwards compatible (add, don't ` +
          `remove or tighten; deprecate first, with an x-sunset date at least ${DEPRECATION_DAYS.stable} days ` +
          'ahead), or, if the break is intended and agreed, raise the major ' +
          'version (the minor version while it is 0.x) and say so in the pull request.',
      );
      return 1;
    }
    error(`check-contract: oasdiff could not compare the contracts${result.error ? `: ${result.error.message}` : ` (exit ${result.status}).`}`);
    return 2;
  } finally {
    rmSync(workspace, { recursive: true, force: true });
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exit(run());
}
