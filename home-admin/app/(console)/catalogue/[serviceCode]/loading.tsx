import { PriceBookLoading } from "@/features/catalogue/PriceBookVersionView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <PriceBookLoading locale={await getLocale()} />;
}
