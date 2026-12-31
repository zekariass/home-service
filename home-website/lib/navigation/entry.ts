import type { MessageKey, Namespace } from "@home-service/i18n/website";

import type { IconName } from "@/components/ui/icons";

/** Where a navigation entry is shown: the site header, or the account area's side navigation. */
export type NavigationArea = "header" | "account";

/** One item of the website's navigation. Features add theirs to the registry, one line each, at the end. */
export interface NavigationEntry {
  /** Stable identifier. Never renamed or reused: the append-only check compares ids. */
  readonly id: string;
  readonly area: NavigationArea;
  /** The route, without the language segment (/account/addresses is shown at /am/account/addresses). */
  readonly href: `/${string}`;
  /**
   * Display position within its area, lowest first. The registry is append-only, so this, not the
   * line order, places an entry where the design shows it (Figma "Customer web / Account": Overview,
   * Orders and visits, Plans, Invoices and receipts, Requests and offers, Addresses, Payment
   * methods, Credits and referrals, People I book for, Settings use 10, 20, … 100).
   */
  readonly order: number;
  /** The feature's own message namespace and the key of the item's label in it. */
  readonly namespace: Namespace;
  readonly labelKey: string;
  readonly icon: IconName | null;
}

/** Declares an entry; the generic ties `labelKey` to `namespace`, so a misspelled key fails the typecheck. */
export function navigationEntry<N extends Namespace>(
  entry: Omit<NavigationEntry, "namespace" | "labelKey"> & { readonly namespace: N; readonly labelKey: MessageKey<N> },
): NavigationEntry {
  return entry;
}

/** The entries of one area, in display order. */
export function entriesOf(registry: readonly NavigationEntry[], area: NavigationArea): NavigationEntry[] {
  return registry.filter((entry) => entry.area === area).sort((a, b) => a.order - b.order);
}

/** The localised path of an entry. */
export function localizedHref(locale: string, href: string): string {
  return href === "/" ? `/${locale}` : `/${locale}${href}`;
}
