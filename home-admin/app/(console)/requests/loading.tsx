import { QueueLoading } from "@/features/requests/QueueView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <QueueLoading locale={await getLocale()} />;
}
