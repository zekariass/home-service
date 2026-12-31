import "server-only";

import type { Locale } from "@home-service/i18n/website";

import { getMarketContext } from "@/lib/market/server";
import { getSession } from "@/lib/session/server";

import { MarketChip } from "./MarketChip";
import { AccountLink } from "./SiteHeader";

/* The header's request-dependent parts. Each reads cookies, so the layout renders it inside
 * <Suspense> and the rest of the page stays prerendered. */

export async function MarketSlot({ locale }: { locale: Locale }) {
  return <MarketChip locale={locale} context={await getMarketContext()} />;
}

export async function AccountSlot({ locale }: { locale: Locale }) {
  return <AccountLink locale={locale} signedIn={(await getSession()) !== null} />;
}
