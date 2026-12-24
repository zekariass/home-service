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
// The base's contracts/ folder is copied out of git into a temporary folder, so the module files
// that the root file references, and the JSON Schemas outside contracts/openapi/ that modules refer
// to (contracts/forms/), resolve on every operating system.
// Exit codes: 0 fine, 1 breaking change without a version bump, 2 cannot compare (for example an
// unknown base ref, oasdiff not installed, or a contract that does not load).
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const CONTRACT_ROOT = 'contracts/openapi/';
/**
 * The folder exported from the base: the contract and the JSON Schemas outside it that it refers
 * to, such as contracts/forms/form-definition.schema.json.
 */
export const CONTRACTS = 'contracts/';
export const ROOT_FILE = `${CONTRACT_ROOT}openapi.yaml`;
export const DEFAULT_BASE_REF = 'origin/main';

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

/**
 * Runs the check in the git repository at `cwd` and returns the exit code.
 * The options default to the real process, so tests can pass their own.
 */
export function run({
  args = process.argv.slice(2),
  env = process.env,
  cwd = fileURLToPath(new URL('..', import.meta.url)),
  oasdiff = runOasdiff,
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
    const files = exportContract(mergeBase, cwd, workspace);
    if (!files.includes(ROOT_FILE)) {
      log(`check-contract: OK, ${baseRef} has no ${ROOT_FILE} yet, so nothing can break.`);
      return 0;
    }

    const result = oasdiff(
      [
        'breaking', join(workspace, ROOT_FILE), join(cwd, ROOT_FILE),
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
