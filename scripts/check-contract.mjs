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
// The base contract is copied out of git into a temporary folder, so the module files that the
// root file references resolve on every operating system.
// Exit codes: 0 fine, 1 breaking change without a version bump, 2 cannot compare (for example an
// unknown base ref, oasdiff not installed, or a contract that does not load).
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const CONTRACT_ROOT = 'contracts/openapi/';
export const ROOT_FILE = `${CONTRACT_ROOT}openapi.yaml`;
export const DEFAULT_BASE_REF = 'origin/main';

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

/** Copies every file under contracts/openapi/ at `commit` into `target`, keeping the layout. */
export function exportContract(commit, cwd, target) {
  const files = git(['ls-tree', '-r', '--name-only', '-z', commit, '--', CONTRACT_ROOT], cwd).split('\0').filter(Boolean);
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
      ['breaking', join(workspace, ROOT_FILE), join(cwd, ROOT_FILE), '--fail-on', 'MISSING-VERSION-BUMP', '--color', 'never'],
      { cwd },
    );
    if (result.stdout) log(result.stdout.trimEnd());
    if (result.stderr) error(result.stderr.trimEnd());

    if (result.status === 0) {
      log(`check-contract: OK compared with ${baseRef}. Breaking changes listed above, if any, come with a version bump.`);
      return 0;
    }
    if (result.status === 1) {
      error(
        `check-contract: the contract has breaking changes compared with ${baseRef} (listed above) and ` +
          `info.version in ${ROOT_FILE} was not raised. Make the change backwards compatible (add, don't ` +
          'remove or tighten; deprecate first), or, if the break is intended and agreed, raise the major ' +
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
