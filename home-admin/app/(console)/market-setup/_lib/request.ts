import "server-only";

import type { Locale } from "@home-service/i18n/admin";

import { getLocale } from "@/lib/i18n/server";
import { getMarketContext } from "@/lib/market/server";
import { requireNavigationAccess, requireStaffSession } from "@/lib/session/session";
import { MARKET_CODE } from "@/features/market-setup/api";

import { marketSetupContext, type MarketSetupContext } from "./context";

/**
 * The start of every page of the screens: a signed-in staff member who may open the
 * "market-setup" entry (else the home page), the locale and the screens' context for the market
 * the page is about. A path whose market code is not a market code is a 404 of the API, shown as
 * the page's error state; it never reaches the API.
 */
export async function marketSetupRequest(marketCode: string | null): Promise<{ locale: Locale; context: MarketSetupContext; code: string | null }> {
  const session = await requireStaffSession();
  const markets = await getMarketContext();
  requireNavigationAccess(session, markets.kind === "loaded" ? markets.selected : null, "market-setup");
  const code = marketCode !== null && MARKET_CODE.test(marketCode) ? marketCode : null;
  const [locale, context] = await Promise.all([getLocale(), marketSetupContext(session, code)]);
  return { locale, context, code };
}

/** A market code in a path that is not one: answered as the API answers an unknown market. */
export const NOT_FOUND = { kind: "failed", status: 404, correlationId: null } as const;
