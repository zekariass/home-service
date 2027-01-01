import "server-only";

import { apiBaseUrl } from "@/lib/api/config";
import { getMarketContext } from "@/lib/market/server";
import { permissionsInMarket, type StaffSession } from "@/lib/session/session";
import { contactAbilities, type ContactAbilities } from "@/features/contacts/access";
import { createCommunicationsApi, type CommunicationsApi } from "@/features/contacts/api";

/** The selected market as these screens need it: its code, name and time zone. */
export interface MarketInfo {
  readonly code: string;
  readonly name: string;
  readonly timeZone: string;
}

export type ContactsContext =
  | { readonly kind: "unconfigured" }
  | { readonly kind: "noMarket" }
  | { readonly kind: "ready"; readonly api: CommunicationsApi; readonly market: MarketInfo; readonly abilities: ContactAbilities };

/**
 * Everything the contact panel, the task page and their server actions need for this request: the
 * API client acting in the selected market (X-Market), the market's time zone (markets.yaml
 * `general.timeZone`, the zone the contract's `timeZone` names), and what the staff member may do.
 */
export async function contactsContext(session: StaffSession): Promise<ContactsContext> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return { kind: "unconfigured" };
  const context = await getMarketContext();
  const selected = context.kind === "loaded" ? context.markets.find((market) => market.code === context.selected) : undefined;
  if (selected === undefined) return { kind: "noMarket" };
  return {
    kind: "ready",
    api: createCommunicationsApi({ baseUrl, market: selected.code }),
    market: { code: selected.code, name: selected.name, timeZone: selected.timeZone },
    abilities: contactAbilities(permissionsInMarket(session, selected.code)),
  };
}
