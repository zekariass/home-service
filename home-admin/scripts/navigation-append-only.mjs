// The append-only rule of the admin navigation registry (AGENTS.md §3), as a pure function shared
// by the unit test and the CI check (check-navigation-append-only.mjs).

/**
 * Returns the problems that make `current` more than an append to `previous`: an id removed,
 * moved or renamed, or a duplicate id. Both are arrays of navigation entry ids, in order.
 * @param {readonly string[]} previous
 * @param {readonly string[]} current
 * @returns {string[]}
 */
export function appendOnlyViolations(previous, current) {
  const problems = [];
  previous.forEach((id, index) => {
    if (current[index] !== id) {
      problems.push(
        current.includes(id)
          ? `"${id}" moved from position ${index + 1} to ${current.indexOf(id) + 1}`
          : `"${id}" was removed or renamed (position ${index + 1})`,
      );
    }
  });
  const seen = new Set();
  for (const id of current) {
    if (seen.has(id)) problems.push(`"${id}" appears more than once`);
    seen.add(id);
  }
  return problems;
}
