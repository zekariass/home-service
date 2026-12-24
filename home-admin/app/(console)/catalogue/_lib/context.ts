import "server-only";

import { cookies } from "next/headers";

import { apiBaseUrl } from "@/lib/api/config";
import { getMarketContext } from "@/lib/market/server";
import { permissionsInMarket, type StaffSession } from "@/lib/session/session";
import { catalogueAbilities, type CatalogueAbilities, type Viewer } from "@/features/catalogue/access";
import { createCatalogueApi, type CatalogueApi } from "@/features/catalogue/api";
import { MADE_VERSIONS_COOKIE, madeVersionIds } from "@/features/catalogue/made-versions";

/** The selected market as these screens need it: its code, time zone and currency. */
export interface MarketInfo {
  readonly code: string;
  readonly name: string;
  readonly timeZone: string;
  readonly currency: string;
}

export type CatalogueContext =
  | { readonly kind: "unconfigured" }
  | { readonly kind: "noMarket" }
  | {
      readonly kind: "ready";
      readonly api: CatalogueApi;
      readonly market: MarketInfo;
      readonly abilities: CatalogueAbilities;
      readonly viewer: Viewer;
    };

/**
 * The staff member's key for the made-versions cookie. The development placeholder has no staff ID
 * (D5), so its display name stands in; P0.12's staff session replaces it with the user ID.
 */
export function staffKey(session: StaffSession): string {
  return `development:${session.displayName}`;
}

/**
 * Everything a page or server action of the screen needs for this request: the API client acting in
 * the selected market (X-Market), the market's time zone and currency, what the staff member may do
 * there, and who they are for the maker-checker check.
 */
export async function catalogueContext(session: StaffSession): Promise<CatalogueContext> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return { kind: "unconfigured" };
  const context = await getMarketContext();
  const selected = context.kind === "loaded" ? context.markets.find((market) => market.code === context.selected) : undefined;
  if (selected === undefined) return { kind: "noMarket" };
  const permissions = permissionsInMarket(session, selected.code);
  const made = madeVersionIds((await cookies()).get(MADE_VERSIONS_COOKIE)?.value, staffKey(session));
  return {
    kind: "ready",
    api: createCatalogueApi({ baseUrl, market: selected.code }),
    market: { code: selected.code, name: selected.name, timeZone: selected.timeZone, currency: selected.defaultCurrency.code },
    abilities: catalogueAbilities(permissions),
    viewer: { permissions, staffId: null, madeVersionIds: made },
  };
}
