import type { NavigationEntry } from "./entry";

/** Whether a staff member holding these permissions (in the selected market) may open the entry. */
export function canOpen(entry: Pick<NavigationEntry, "permission">, permissions: readonly string[]): boolean {
  return entry.permission === null || permissions.includes(entry.permission);
}

/**
 * The entries a staff member sees, in registry order: those whose permission they hold in the
 * selected market, and those that need none. This only shapes the menu. Each page checks the same
 * permission again, and the API enforces it on every request (identity module, Design §9.2).
 */
export function visibleNavigation<E extends Pick<NavigationEntry, "permission">>(
  entries: readonly E[],
  permissions: readonly string[],
): E[] {
  return entries.filter((entry) => canOpen(entry, permissions));
}

/** Every permission the registry refers to, sorted, without duplicates. */
export function permissionsUsedBy(entries: readonly Pick<NavigationEntry, "permission">[]): string[] {
  return [...new Set(entries.flatMap((entry) => (entry.permission === null ? [] : [entry.permission])))].sort();
}
