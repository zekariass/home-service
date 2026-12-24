#!/usr/bin/env node
// CI check (admin job): the navigation registry's lock file only grows at the end compared with a
// base commit. Usage, from anywhere in the repository: node home-admin/scripts/check-navigation-append-only.mjs <base>
// Exit status: 0 append-only (or no lock file at the base yet), 1 not append-only, 2 usage error,
// invalid base or git failure. The unit test (test/navigation-registry.test.ts) keeps the lock
// file equal to the registry, so together they reject a removed, reordered, renamed, re-routed or
// loosened navigation entry.
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

import { appendOnlyViolations, parseLock, readLockAtBase } from "./navigation-append-only.mjs";

const LOCK = "home-admin/lib/navigation/registry.lock.jsonl";
const base = process.argv[2];
if (!base) {
  console.error("Usage: check-navigation-append-only.mjs <base commit>");
  process.exit(2);
}

const repositoryRoot = fileURLToPath(new URL("../..", import.meta.url));
const runGit = (args) => {
  const result = spawnSync("git", args, { cwd: repositoryRoot, encoding: "utf8" });
  return { status: result.status, stdout: result.stdout ?? "", stderr: result.stderr ?? String(result.error ?? "") };
};

const atBase = readLockAtBase(base, LOCK, runGit);
if (atBase.kind === "invalid-base" || atBase.kind === "error") {
  console.error(`Cannot check the navigation registry against ${base}: ${atBase.message}`);
  process.exit(2);
}
if (atBase.kind === "absent") {
  console.log(`${LOCK} does not exist at ${base}: nothing to compare with.`);
  process.exit(0);
}

let previous;
let current;
try {
  previous = parseLock(atBase.text);
  current = parseLock(readFileSync(fileURLToPath(new URL("../lib/navigation/registry.lock.jsonl", import.meta.url)), "utf8"));
} catch (error) {
  console.error(`Cannot read the navigation registry's lock file: ${error.message}`);
  process.exit(2);
}

const problems = appendOnlyViolations(previous, current);
if (problems.length > 0) {
  console.error(`The admin navigation registry is append-only (AGENTS.md §3); compared with ${base}:`);
  for (const problem of problems) console.error(`  - ${problem}`);
  console.error("Add new entries at the end of lib/navigation/registry.ts and registry.lock.jsonl; never remove, reorder or re-route one.");
  process.exit(1);
}
console.log(`Navigation registry: ${current.length} entries, append-only against ${base}.`);
