import { isOneOf, MARKET_STATUSES } from "@/features/market-setup/enums";
import { loadMarketList } from "@/features/market-setup/load";
import { MarketListView } from "@/features/market-setup/MarketListView";
import { Unconfigured } from "@/features/market-setup/ui";

import { createMarketAction } from "./actions";
import { marketSetupRequest } from "./_lib/request";

export default async function MarketSetupPage({ searchParams }: PageProps<"/market-setup">) {
  const { locale, context } = await marketSetupRequest(null);
  if (context.kind !== "ready") return <Unconfigured locale={locale} />;
  const value = (await searchParams).status;
  const status = typeof value === "string" && isOneOf(MARKET_STATUSES, value) ? value : null;
  const state = await loadMarketList(context.api, status ?? undefined, context.abilities.createMarkets);
  return <MarketListView locale={locale} state={state} status={status} canCreate={context.abilities.createMarkets} create={createMarketAction} />;
}
