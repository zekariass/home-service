import "server-only";

import { cookies } from "next/headers";
import { cache } from "react";

import { apiBaseUrl } from "@/lib/api/config";
import { createApiClient, type ApiClient, type ApiResult, type MarketList } from "@/lib/api/client";

import { MARKET_COOKIE, resolveSelectedMarket } from "./selection";

export type MarketContext =
  | { readonly kind: "unconfigured" }
  | { readonly kind: "loaded"; readonly markets: MarketList["items"]; readonly selected: string | null }
  | { readonly kind: "failed"; readonly result: Extract<ApiResult<MarketList>, { ok: false }> };

/**
 * The active markets (for the switcher) and the selected one, once per render pass. The list is
 * platform-wide reference data, so it is fetched without X-Market; the selection is validated
 * against it before any market-scoped call uses it.
 */
export const getMarketContext = cache(async (): Promise<MarketContext> => {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return { kind: "unconfigured" };
  const result = await createApiClient({ baseUrl, market: null }).listMarkets();
  if (!result.ok) return { kind: "failed", result };
  const remembered = (await cookies()).get(MARKET_COOKIE)?.value;
  return { kind: "loaded", markets: result.data.items, selected: resolveSelectedMarket(result.data.items, remembered) };
});

/** An API client acting in the selected market (X-Market), or null if the API is not configured. */
export async function apiForSelectedMarket(): Promise<{ client: ApiClient; market: string | null } | null> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return null;
  const context = await getMarketContext();
  const market = context.kind === "loaded" ? context.selected : null;
  return { client: createApiClient({ baseUrl, market }), market };
}
