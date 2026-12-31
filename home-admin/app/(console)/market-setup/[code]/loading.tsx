import { MarketPageLoading } from "@/features/market-setup/MarketPackView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <MarketPageLoading locale={await getLocale()} />;
}
