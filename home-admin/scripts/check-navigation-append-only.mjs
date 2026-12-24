#!/usr/bin/env node
// CI check (admin job): the navigation registry's lock file only grows at the end compared with a
// base commit. Usage, from the repository root: node home-admin/scripts/check-navigation-append-only.mjs <base>
// The unit test (test/navigation-registry.test.ts) keeps the lock file equal to the registry, so
// together they reject a removed, reordered or renamed navigation entry.
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";

import { appendOnlyViolations } from "./navigation-append-only.mjs";

const LOCK = "home-admin/lib/navigation/registry.lock.json";
const base = process.argv[2];
if (!base) {
  console.error("Usage: check-navigation-append-only.mjs <base commit>");
  process.exit(2);
}

let previous;
try {
  previous = JSON.parse(execFileSync("git", ["show", `${base}:${LOCK}`], { encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }));
} catch {
  console.log(`${LOCK} does not exist at ${base}: nothing to compare with.`);
  process.exit(0);
}
const current = JSON.parse(readFileSync(fileURLToPath(new URL("../lib/navigation/registry.lock.json", import.meta.url)), "utf8"));

const problems = appendOnlyViolations(previous, current);
if (problems.length > 0) {
  console.error(`The admin navigation registry is append-only (AGENTS.md §3); compared with ${base}:`);
  for (const problem of problems) console.error(`  - ${problem}`);
  console.error("Add new entries at the end of lib/navigation/registry.ts and registry.lock.json; never remove or reorder one.");
  process.exit(1);
}
console.log(`Navigation registry: ${current.length} entries, append-only against ${base}.`);
