import "server-only";

import { cookies } from "next/headers";

import { apiBaseUrl } from "@/lib/api/config";
import { permissionsInMarket, type StaffSession } from "@/lib/session/session";
import { marketSetupAbilities, type MarketSetupAbilities, type Viewer } from "@/features/market-setup/access";
import { createMarketSetupApi, type MarketSetupApi } from "@/features/market-setup/api";
import { MADE_VERSIONS_COOKIE, madeVersionIds } from "@/features/market-setup/made-versions";

export type MarketSetupContext =
  | { readonly kind: "unconfigured" }
  | {
      readonly kind: "ready";
      readonly api: MarketSetupApi;
      readonly abilities: MarketSetupAbilities;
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
 * Everything a page or server action of the screens needs: the API client, what the staff member
 * may do in the market the page is about (its code is in the path, not the market switcher's
 * selection: a DRAFT market is not in the switcher), and who they are for the maker-checker check.
 * `marketCode` null: the cross-market list, where the permissions of no market apply
 * (`markets.create-markets` belongs to none, Q1).
 */
export async function marketSetupContext(session: StaffSession, marketCode: string | null): Promise<MarketSetupContext> {
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return { kind: "unconfigured" };
  const permissions = permissionsInMarket(session, marketCode);
  const made = madeVersionIds((await cookies()).get(MADE_VERSIONS_COOKIE)?.value, staffKey(session));
  return {
    kind: "ready",
    api: createMarketSetupApi({ baseUrl }),
    abilities: marketSetupAbilities(permissions),
    viewer: { permissions, staffId: null, madeVersionIds: made },
  };
}
