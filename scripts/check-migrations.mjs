#!/usr/bin/env node
// Checks the Flyway migrations of a branch against its base ref (AGENTS.md section 3).
//
//   node scripts/check-migrations.mjs [base-ref]
//
// The base ref comes from the first argument, else MIGRATIONS_BASE_REF, else origin/main.
// It fails when, compared with the base ref:
//   - a migration that exists on the base ref was modified, renamed or deleted;
//   - a new migration is not named V<yyyyMMdd>_<HHmm>__<snake_case_description>.sql
//     inside a module folder (db/migration/<module>/);
//   - a new migration's version is not later than every migration on the base ref,
//     or two migrations share a version.
// Changes are what this branch did since it left the base ref (the merge base). The
// "later than" rule uses the base ref's tip, so a branch whose migration was overtaken
// by one merged meanwhile has to rename its migration while rebasing.
// Files whose name starts with a dot (such as .gitkeep) are ignored.
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const MIGRATION_ROOT = 'home-service-api/src/main/resources/db/migration/';
export const DEFAULT_BASE_REF = 'origin/main';

const MODULE_PATTERN = /^[a-z][a-z0-9_]*$/;
const FILE_PATTERN = /^V(\d{4})(\d{2})(\d{2})_(\d{2})(\d{2})__([a-z][a-z0-9]*(?:_[a-z0-9]+)*)\.sql$/;
const EXAMPLE = 'V20261223_1430__assignment_holds.sql';

/**
 * Splits a migration path into its module and file name.
 * Returns null for paths outside the migration root and for ignored dotfiles.
 */
export function describePath(path) {
  if (!path.startsWith(MIGRATION_ROOT)) return null;
  const parts = path.slice(MIGRATION_ROOT.length).split('/');
  const fileName = parts.at(-1);
  if (fileName.startsWith('.')) return null;
  return { path, fileName, module: parts.length === 2 ? parts[0] : null, depth: parts.length };
}

/**
 * Parses a migration file name. Returns { version } with a sortable 12-digit version
 * (yyyyMMddHHmm), or { error } explaining why the name is not valid.
 */
export function parseMigrationName(fileName) {
  const match = FILE_PATTERN.exec(fileName);
  if (!match) {
    return { error: `name must match V<yyyyMMdd>_<HHmm>__<snake_case_description>.sql, for example ${EXAMPLE}` };
  }
  const [, year, month, day, hour, minute] = match.map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  const validDate = date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
  if (!validDate) return { error: `${match[1]}${match[2]}${match[3]} is not a valid date (yyyyMMdd)` };
  if (hour > 23 || minute > 59) return { error: `${match[4]}${match[5]} is not a valid time (HHmm)` };
  return { version: match.slice(1, 6).join('') };
}

/** Formats a 12-digit version as it appears in file names, for messages. */
function formatVersion(version) {
  return `V${version.slice(0, 8)}_${version.slice(8)}`;
}

/**
 * The decision logic, free of git so it can be tested.
 *
 * @param {object} input
 * @param {{status: string, path: string, oldPath?: string}[]} input.changes
 *   What the branch changed since the merge base, as `git diff --name-status`
 *   reports it (A added, M modified, D deleted, R renamed, T type changed, C copied).
 * @param {string[]} input.baseFiles Every file under the migration root on the base ref.
 * @returns {string[]} One message per problem; empty when the migrations are fine.
 */
export function checkMigrations({ changes, baseFiles }) {
  const errors = [];
  const added = [];

  for (const change of changes) {
    const status = change.status[0];
    const target = describePath(change.path);
    const source = change.oldPath ? describePath(change.oldPath) : null;

    if (status === 'R') {
      if (source) errors.push(`${change.oldPath}: an existing migration was renamed to ${change.path}. Never edit a merged migration; add a new one instead.`);
      if (target) added.push(target);
    } else if (status === 'A' || status === 'C') {
      if (target) added.push(target);
    } else if (status === 'D') {
      if (target) errors.push(`${change.path}: an existing migration was deleted. Never edit a merged migration; add a new one instead.`);
    } else if (target) {
      errors.push(`${change.path}: an existing migration was modified. Never edit a merged migration; add a new one instead.`);
    }
  }

  const existing = [];
  for (const path of baseFiles) {
    const described = describePath(path);
    if (!described) continue;
    const parsed = parseMigrationName(described.fileName);
    if (parsed.version) existing.push({ path, version: parsed.version });
  }
  const highest = existing.reduce((max, m) => (m.version > max.version ? m : max), { version: '' });

  const seen = new Map(existing.map((m) => [m.version, m.path]));
  for (const migration of added) {
    if (!migration.module) {
      errors.push(`${migration.path}: a migration must sit directly in a module folder, db/migration/<module>/${EXAMPLE}`);
      continue;
    }
    if (!MODULE_PATTERN.test(migration.module)) {
      errors.push(`${migration.path}: module folder "${migration.module}" must be lower case (a-z, 0-9, _), like the backend package`);
    }
    const parsed = parseMigrationName(migration.fileName);
    if (parsed.error) {
      errors.push(`${migration.path}: ${parsed.error}`);
      continue;
    }
    if (highest.path && parsed.version <= highest.version) {
      errors.push(
        `${migration.path}: version ${formatVersion(parsed.version)} must be later than ${formatVersion(highest.version)} ` +
          `(${highest.path}), the latest migration on the base branch. Rename it with a later timestamp.`,
      );
    } else if (seen.has(parsed.version)) {
      errors.push(`${migration.path}: version ${formatVersion(parsed.version)} is also used by ${seen.get(parsed.version)}. Every migration needs its own version.`);
    }
    seen.set(parsed.version, migration.path);
  }

  return errors;
}

/** Parses `git diff --name-status -z` output into change records. */
export function parseNameStatus(output) {
  const tokens = output.split('\0').filter((token) => token !== '');
  const changes = [];
  for (let i = 0; i < tokens.length; ) {
    const status = tokens[i++];
    if (status[0] === 'R' || status[0] === 'C') {
      changes.push({ status, oldPath: tokens[i++], path: tokens[i++] });
    } else {
      changes.push({ status, path: tokens[i++] });
    }
  }
  return changes;
}

function git(args, cwd) {
  return execFileSync('git', args, { cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 64 * 1024 * 1024 });
}

function main() {
  const baseRef = process.argv[2] || process.env.MIGRATIONS_BASE_REF || DEFAULT_BASE_REF;
  const cwd = fileURLToPath(new URL('..', import.meta.url));

  let changes;
  let baseFiles;
  try {
    git(['rev-parse', '--verify', '--quiet', `${baseRef}^{commit}`], cwd);
    const mergeBase = git(['merge-base', baseRef, 'HEAD'], cwd).trim();
    changes = parseNameStatus(git(['diff', '--name-status', '-z', '-M', mergeBase, 'HEAD', '--', MIGRATION_ROOT], cwd));
    baseFiles = git(['ls-tree', '-r', '--name-only', '-z', baseRef, '--', MIGRATION_ROOT], cwd).split('\0').filter(Boolean);
  } catch (error) {
    const detail = error.stderr?.toString().trim() || error.message;
    console.error(`check-migrations: cannot compare with base ref "${baseRef}". Fetch it first (CI needs fetch-depth: 0).`);
    if (detail) console.error(detail);
    process.exit(2);
  }

  const errors = checkMigrations({ changes, baseFiles });
  const addedCount = changes.filter((c) => /^[ACR]/.test(c.status) && describePath(c.path)).length;
  const baseCount = baseFiles.filter((path) => describePath(path)).length;
  if (errors.length > 0) {
    console.error(`check-migrations: ${errors.length} problem(s) compared with ${baseRef}:`);
    for (const message of errors) console.error(`  - ${message}`);
    process.exit(1);
  }
  console.log(`check-migrations: OK compared with ${baseRef} (${addedCount} new, ${baseCount} on base).`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main();
}
