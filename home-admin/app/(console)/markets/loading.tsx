import { MarketsLoading } from "@/features/markets/MarketsView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <MarketsLoading locale={await getLocale()} />;
}
