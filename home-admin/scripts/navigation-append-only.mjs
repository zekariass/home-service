// The append-only rule of the admin navigation registry (AGENTS.md §3), as pure functions shared by
// the unit test and the CI check (check-navigation-append-only.mjs).
//
// The lock file, lib/navigation/registry.lock.jsonl, has one line per navigation entry, in order:
// {"id":"…","href":"…","permission":"<module>.<action>" | null}. These are the parts of an entry
// that decide where it is and who may open it. Its label and icon are not locked: changing them is
// an ordinary review.

/**
 * @typedef {{ id: string, href: string, permission: string | null }} LockedEntry
 */

/**
 * Parses the lock file. Throws on a line that is not an entry.
 * @param {string} text
 * @returns {LockedEntry[]}
 */
export function parseLock(text) {
  return text
    .split(/\r?\n/)
    .map((line, index) => ({ line: line.trim(), number: index + 1 }))
    .filter(({ line }) => line.length > 0)
    .map(({ line, number }) => {
      let value;
      try {
        value = JSON.parse(line);
      } catch {
        throw new Error(`registry.lock.jsonl line ${number} is not JSON`);
      }
      const keys = value !== null && typeof value === "object" && !Array.isArray(value) ? Object.keys(value).sort().join(",") : "";
      if (
        keys !== "href,id,permission" ||
        typeof value.id !== "string" ||
        typeof value.href !== "string" ||
        (value.permission !== null && typeof value.permission !== "string")
      ) {
        throw new Error(`registry.lock.jsonl line ${number} must be {"id","href","permission"} with string values (permission may be null)`);
      }
      return { id: value.id, href: value.href, permission: value.permission };
    });
}

/**
 * Formats entries as the lock file: one entry per line, in order.
 * @param {readonly LockedEntry[]} entries
 * @returns {string}
 */
export function formatLock(entries) {
  return entries.map(({ id, href, permission }) => JSON.stringify({ id, href, permission }) + "\n").join("");
}

/**
 * Returns the problems that make `current` more than an append to `previous`:
 *   - an entry removed, moved or renamed (its id at another position, or gone);
 *   - an entry's route changed;
 *   - an entry's permission changed, except from none to one (requiring a permission where none
 *     was needed only narrows who sees the item; dropping or swapping one widens it);
 *   - a duplicate id or route.
 * @param {readonly LockedEntry[]} previous
 * @param {readonly LockedEntry[]} current
 * @returns {string[]}
 */
export function appendOnlyViolations(previous, current) {
  const problems = [];
  const currentIds = current.map((entry) => entry.id);
  previous.forEach((before, index) => {
    const after = current[index];
    if (after === undefined || after.id !== before.id) {
      problems.push(
        currentIds.includes(before.id)
          ? `"${before.id}" moved from position ${index + 1} to ${currentIds.indexOf(before.id) + 1}`
          : `"${before.id}" was removed or renamed (position ${index + 1})`,
      );
      return;
    }
    if (after.href !== before.href) {
      problems.push(`"${before.id}" changed its route from ${before.href} to ${after.href}`);
    }
    if (after.permission !== before.permission && before.permission !== null) {
      problems.push(
        after.permission === null
          ? `"${before.id}" no longer needs ${before.permission}`
          : `"${before.id}" changed its permission from ${before.permission} to ${after.permission}`,
      );
    }
  });
  for (const [label, values] of [
    ["id", currentIds],
    ["route", current.map((entry) => entry.href)],
  ]) {
    const seen = new Set();
    for (const value of values) {
      if (seen.has(value)) problems.push(`${label} "${value}" appears more than once`);
      seen.add(value);
    }
  }
  return problems;
}

/**
 * Reads the lock file as it is at the base commit, telling an invalid base apart from a lock file
 * that does not exist there yet (its first introduction) and from any other git failure.
 * `runGit(args)` runs git and returns its exit status, standard output and standard error.
 * @param {string} base
 * @param {string} path the lock file's path from the repository root
 * @param {(args: string[]) => { status: number | null, stdout: string, stderr: string }} runGit
 * @returns {{ kind: "invalid-base", message: string } | { kind: "absent" } | { kind: "present", text: string } | { kind: "error", message: string }}
 */
export function readLockAtBase(base, path, runGit) {
  const commit = runGit(["rev-parse", "--verify", "--quiet", `${base}^{commit}`]);
  if (commit.status !== 0 || commit.stdout.trim().length === 0) {
    return { kind: "invalid-base", message: `"${base}" is not a commit in this clone (fetch it, or check the ref)` };
  }
  const sha = commit.stdout.trim();
  const exists = runGit(["cat-file", "-e", `${sha}:${path}`]);
  if (exists.status !== 0) {
    // cat-file -e fails both for a missing path and for a broken object; only an empty listing of
    // the path in the commit's tree means "not there yet".
    const listing = runGit(["ls-tree", "--name-only", sha, "--", path]);
    if (listing.status === 0 && listing.stdout.trim().length === 0) return { kind: "absent" };
    return { kind: "error", message: (exists.stderr || listing.stderr || `git cat-file failed for ${path}`).trim() };
  }
  const shown = runGit(["show", `${sha}:${path}`]);
  if (shown.status !== 0) return { kind: "error", message: (shown.stderr || `git show failed for ${path}`).trim() };
  return { kind: "present", text: shown.stdout };
}
