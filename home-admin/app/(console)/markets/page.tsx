import { MarketsView } from "@/features/markets/MarketsView";
import { loadMarkets } from "@/features/markets/load";
import { getLocale } from "@/lib/i18n/server";
import { apiForSelectedMarket } from "@/lib/market/server";
import { requireNavigationAccess, requireStaffSession } from "@/lib/session/session";

export default async function MarketsPage() {
  const session = await requireStaffSession();
  const api = await apiForSelectedMarket();
  requireNavigationAccess(session, api?.market ?? null, "markets");
  const [locale, state] = await Promise.all([getLocale(), loadMarkets(api?.client ?? null)]);
  return <MarketsView locale={locale} state={state} />;
}
