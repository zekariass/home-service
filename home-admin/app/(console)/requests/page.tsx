import { loadQueue, queueParams } from "@/features/requests/load";
import { ContextProblem, QueueView } from "@/features/requests/QueueView";

import { requestsRequest } from "./_lib/request";

export default async function RequestQueuePage({ searchParams }: PageProps<"/requests">) {
  const { locale, context } = await requestsRequest();
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} />;
  const params = queueParams(await searchParams);
  const state = await loadQueue(context.api, params);
  return <QueueView locale={locale} marketName={context.market.name} timeZone={context.market.timeZone} params={params} state={state} renderedAt={new Date().getTime()} />;
}
