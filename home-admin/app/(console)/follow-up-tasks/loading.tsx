import { TasksLoading } from "@/features/contacts/MyTasksView";
import { getLocale } from "@/lib/i18n/server";

export default async function Loading() {
  return <TasksLoading locale={await getLocale()} />;
}
