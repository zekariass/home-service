import "server-only";

import type { Locale } from "@home-service/i18n/admin";

import { getLocale } from "@/lib/i18n/server";
import { getMarketContext } from "@/lib/market/server";
import { requireNavigationAccess, requireStaffSession } from "@/lib/session/session";

import { catalogueContext, type CatalogueContext } from "./context";

/**
 * The start of every page of the screen: a signed-in staff member who may open the "catalogue"
 * entry in the selected market (else the home page), the locale and the screen's context.
 */
export async function catalogueRequest(): Promise<{ locale: Locale; context: CatalogueContext }> {
  const session = await requireStaffSession();
  const markets = await getMarketContext();
  requireNavigationAccess(session, markets.kind === "loaded" ? markets.selected : null, "catalogue");
  const [locale, context] = await Promise.all([getLocale(), catalogueContext(session)]);
  return { locale, context };
}

/** A page the staff member may not see (a permission beyond the entry's): the 403 error state. */
export const FORBIDDEN = { kind: "failed", status: 403, correlationId: null } as const;
