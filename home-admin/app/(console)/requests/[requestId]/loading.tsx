import { RequestLoading } from "@/features/requests/RequestView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <RequestLoading locale={await getLocale()} />;
}
