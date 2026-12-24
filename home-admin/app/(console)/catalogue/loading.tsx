import { CatalogueLoading } from "@/features/catalogue/ServicesView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <CatalogueLoading locale={await getLocale()} />;
}
