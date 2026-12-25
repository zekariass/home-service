import { navigationEntry, type NavigationEntry } from "./entry";

/**
 * The website's navigation registry: the header links and the account area's side navigation.
 *
 * APPEND-ONLY (AGENTS.md §3, "Admin and website routes"). A feature task adds exactly one line at
 * the end of the list (with an `order` that puts it where the design shows it) and appends the same
 * entry's id, area and route as one line to `registry.lock.jsonl`. Never remove, reorder, rename or
 * re-route an entry. `test/navigation-registry.test.ts` fails when the list and the lock file
 * differ, and `scripts/check-navigation-append-only.mjs` (CI, website job) fails when the lock file
 * is not an append to the base branch's.
 */
export const navigationRegistry: readonly NavigationEntry[] = [
  navigationEntry({ id: "how-it-works", area: "header", href: "/#how-it-works", order: 20, namespace: "websiteShell", labelKey: "nav.howItWorks", icon: null }),
  navigationEntry({ id: "account-overview", area: "account", href: "/account", order: 10, namespace: "websiteAccount", labelKey: "nav.overview", icon: "home" }),
  navigationEntry({ id: "account-addresses", area: "account", href: "/account/addresses", order: 60, namespace: "websiteAccount", labelKey: "nav.addresses", icon: "pin" }),
  navigationEntry({ id: "account-settings", area: "account", href: "/account/settings", order: 100, namespace: "websiteAccount", labelKey: "nav.settings", icon: "user" }),
  navigationEntry({ id: "account-orders", area: "account", href: "/account/orders", order: 20, namespace: "websiteOrders", labelKey: "nav.orders", icon: "calendar" }),
  navigationEntry({ id: "account-requests", area: "account", href: "/account/requests", order: 50, namespace: "websiteRequests", labelKey: "nav.requests", icon: "chat" }),
  navigationEntry({ id: "account-invoices", area: "account", href: "/account/invoices", order: 40, namespace: "websitePayments", labelKey: "nav.invoices", icon: "file-text" }),
];
