import type { MessageKey, Namespace } from "@home-service/i18n/admin";

import type { IconName } from "@/components/icons";

/**
 * One item of the admin console's navigation (the sidebar). Features add theirs to the registry
 * (`registry.ts`), one line each, at the end.
 */
export interface NavigationEntry {
  /** Stable identifier. Never renamed or reused: the append-only check compares ids. */
  readonly id: string;
  /** The route the item opens, an app route under `app/(console)/`. */
  readonly href: `/${string}`;
  /** The feature's own message namespace and the key of the item's label in it. */
  readonly namespace: Namespace;
  readonly labelKey: string;
  /**
   * The staff permission the item needs in the selected market, as the identity module names it
   * (`<module>.<action>`, Permission.java). `null`: any signed-in staff member sees it.
   */
  readonly permission: string | null;
  readonly icon: IconName;
}

/** Same rule as identity's Permission.FORMAT and the staff_role_permissions.permission column. */
export const PERMISSION_FORMAT = /^[a-z]+(\.[a-z0-9-]+)+$/;

/**
 * Declares a navigation entry. The generic ties `labelKey` to `namespace`, so a misspelled label
 * key fails the typecheck, and the permission is checked against the identity module's format.
 */
export function navigationEntry<N extends Namespace>(
  entry: Omit<NavigationEntry, "namespace" | "labelKey"> & { readonly namespace: N; readonly labelKey: MessageKey<N> },
): NavigationEntry {
  if (entry.permission !== null && (entry.permission.length > 100 || !PERMISSION_FORMAT.test(entry.permission))) {
    throw new Error(`Navigation entry "${entry.id}": "${entry.permission}" is not a permission code`);
  }
  return entry;
}
