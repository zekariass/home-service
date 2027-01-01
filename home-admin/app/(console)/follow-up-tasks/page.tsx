import { loadMyTasks, taskParams } from "@/features/contacts/load";
import { MyTasksView, TasksContextProblem } from "@/features/contacts/MyTasksView";

import { completeTaskAction, reassignTaskAction } from "./actions";
import { tasksRequest } from "./_lib/request";

export default async function MyFollowUpTasksPage({ searchParams }: PageProps<"/follow-up-tasks">) {
  const { locale, context } = await tasksRequest();
  if (context.kind !== "ready") return <TasksContextProblem locale={locale} kind={context.kind} />;
  const params = taskParams(await searchParams);
  const state = await loadMyTasks(context.api, params);
  return (
    <MyTasksView
      locale={locale}
      marketName={context.market.name}
      market={context.market.code}
      params={params}
      state={state}
      abilities={context.abilities}
      actions={{ complete: completeTaskAction, reassign: reassignTaskAction }}
    />
  );
}
