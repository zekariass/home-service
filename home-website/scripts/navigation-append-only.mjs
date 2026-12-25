// The append-only rule of the website's navigation registry (AGENTS.md §3), as pure functions
// shared by the unit test and the CI check (check-navigation-append-only.mjs). The same rule as the
// admin console's registry (home-admin/scripts/navigation-append-only.mjs), for the website's lock
// lines: {"id":"…","area":"header" | "account","href":"…"}, one per entry, in order. An entry's
// label, icon and display order are not locked: changing them is an ordinary review.

/**
 * @typedef {{ id: string, area: string, href: string }} LockedEntry
 */

/**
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
      if (keys !== "area,href,id" || typeof value.id !== "string" || typeof value.href !== "string" || !["header", "account"].includes(value.area)) {
        throw new Error(`registry.lock.jsonl line ${number} must be {"id","area","href"} with string values (area "header" or "account")`);
      }
      return { id: value.id, area: value.area, href: value.href };
    });
}

/**
 * @param {readonly LockedEntry[]} entries
 * @returns {string}
 */
export function formatLock(entries) {
  return entries.map(({ id, area, href }) => JSON.stringify({ id, area, href }) + "\n").join("");
}

/**
 * The problems that make `current` more than an append to `previous`: an entry removed, moved or
 * renamed; an entry's area or route changed; a duplicate id or route.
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
    if (after.href !== before.href) problems.push(`"${before.id}" changed its route from ${before.href} to ${after.href}`);
    if (after.area !== before.area) problems.push(`"${before.id}" moved from the ${before.area} to the ${after.area} navigation`);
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
 * Reads the lock file as it is at the base commit (as the admin console's check does).
 * @param {string} base
 * @param {string} path
 * @param {(args: string[]) => { status: number | null, stdout: string, stderr: string }} runGit
 */
export function readLockAtBase(base, path, runGit) {
  const commit = runGit(["rev-parse", "--verify", "--quiet", `${base}^{commit}`]);
  if (commit.status !== 0 || commit.stdout.trim().length === 0) {
    return { kind: "invalid-base", message: `"${base}" is not a commit in this clone (fetch it, or check the ref)` };
  }
  const sha = commit.stdout.trim();
  const exists = runGit(["cat-file", "-e", `${sha}:${path}`]);
  if (exists.status !== 0) {
    const listing = runGit(["ls-tree", "--name-only", sha, "--", path]);
    if (listing.status === 0 && listing.stdout.trim().length === 0) return { kind: "absent" };
    return { kind: "error", message: (exists.stderr || listing.stderr || `git cat-file failed for ${path}`).trim() };
  }
  const shown = runGit(["show", `${sha}:${path}`]);
  if (shown.status !== 0) return { kind: "error", message: (shown.stderr || `git show failed for ${path}`).trim() };
  return { kind: "present", text: shown.stdout };
}
