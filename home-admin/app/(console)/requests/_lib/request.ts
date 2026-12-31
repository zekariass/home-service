import "server-only";

import type { Locale } from "@home-service/i18n/admin";

import { getLocale } from "@/lib/i18n/server";
import { getMarketContext } from "@/lib/market/server";
import { requireNavigationAccess, requireStaffSession } from "@/lib/session/session";

import { requestsContext, type RequestsContext } from "./context";

/**
 * The start of every page of the screens: a signed-in staff member who may open the "requests"
 * entry in the selected market (else the home page), the locale and the screens' context.
 */
export async function requestsRequest(): Promise<{ locale: Locale; context: RequestsContext }> {
  const session = await requireStaffSession();
  const markets = await getMarketContext();
  requireNavigationAccess(session, markets.kind === "loaded" ? markets.selected : null, "requests");
  const [locale, context] = await Promise.all([getLocale(), requestsContext(session)]);
  return { locale, context };
}
