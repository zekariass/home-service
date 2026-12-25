import "server-only";

import { apiBaseUrl } from "@/lib/api/config";
import { getMarketContext } from "@/lib/market/server";
import { permissionsInMarket, type StaffSession } from "@/lib/session/session";
import { requestAbilities, type RequestAbilities } from "@/features/requests/access";
import { createBookingApi, type BookingApi } from "@/features/requests/api";

/** The selected market as these screens need it: its code, name and time zone. */
export interface MarketInfo {
  readonly code: string;
  readonly name: string;
  readonly timeZone: string;
}

export type RequestsContext =
  | { readonly kind: "unconfigured" }
  | { readonly kind: "noMarket" }
  | { readonly kind: "ready"; readonly api: BookingApi; readonly market: MarketInfo; readonly abilities: RequestAbilities };

/**
 * Everything a page or server action of the screens needs for this request: the API client acting
 * in the selected market (X-Market), the market's time zone, and what the staff member may do there.
 */
export async function requestsContext(session: StaffSession): Promise<RequestsContext> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return { kind: "unconfigured" };
  const context = await getMarketContext();
  const selected = context.kind === "loaded" ? context.markets.find((market) => market.code === context.selected) : undefined;
  if (selected === undefined) return { kind: "noMarket" };
  return {
    kind: "ready",
    api: createBookingApi({ baseUrl, market: selected.code }),
    market: { code: selected.code, name: selected.name, timeZone: selected.timeZone },
    abilities: requestAbilities(permissionsInMarket(session, selected.code)),
  };
}
