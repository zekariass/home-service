import { navigationEntry, type NavigationEntry } from "./entry";

/**
 * The admin console's navigation registry: every sidebar item, in display order.
 *
 * APPEND-ONLY (AGENTS.md §3, "Admin and website routes"). A feature task adds exactly one line at
 * the end of the list and appends the same id to `registry.lock.json`. Never remove, reorder or
 * rename an entry. `test/navigation-registry.test.ts` fails when the list and the lock file differ
 * or the lock file is not a prefix of the list, and `scripts/check-navigation-append-only.mjs`
 * (CI, admin job) fails when the lock file no longer starts with the base branch's lock file.
 *
 * Which items a staff member sees is decided by `visibleNavigation` from their permissions in the
 * selected market; the page itself checks the same permission (see lib/navigation/access.ts).
 */
export const navigationRegistry: readonly NavigationEntry[] = [
  // OPEN-QUESTION (https://github.com/zekariass/home-service/pull/47): the identity module names
  // no market-configuration permission yet and seeds no roles. GET /api/v1/markets is public
  // reference data, so this read-only list needs none for now; the Market Pack screens that edit
  // configuration will need one.
  navigationEntry({ id: "markets", href: "/markets", namespace: "adminMarkets", labelKey: "navigation.label", permission: null, icon: "globe" }),
];
