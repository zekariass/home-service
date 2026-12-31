import { MarketListLoading } from "@/features/market-setup/MarketListView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <MarketListLoading locale={await getLocale()} />;
}
