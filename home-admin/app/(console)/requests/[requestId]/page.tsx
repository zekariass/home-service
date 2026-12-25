import { loadRequest } from "@/features/requests/load";
import { ContextProblem } from "@/features/requests/QueueView";
import { RequestView } from "@/features/requests/RequestView";

import {
  createOfferAction,
  declineRequestAction,
  requestClarificationAction,
  reviseOfferAction,
  sendOfferAction,
  startReviewAction,
  updateOfferDraftAction,
  withdrawOfferAction,
} from "../actions";
import { requestsRequest } from "../_lib/request";

export default async function RequestReviewPage({ params }: PageProps<"/requests/[requestId]">) {
  const { requestId } = await params;
  const { locale, context } = await requestsRequest();
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} />;
  const state = await loadRequest(context.api, requestId);
  return (
    <RequestView
      locale={locale}
      state={state}
      abilities={context.abilities}
      market={context.market}
      renderedAt={new Date().getTime()}
      requestId={requestId}
      actions={{
        startReview: startReviewAction,
        requestClarification: requestClarificationAction,
        decline: declineRequestAction,
        createOffer: createOfferAction,
        updateDraft: updateOfferDraftAction,
        send: sendOfferAction,
        withdraw: withdrawOfferAction,
        revise: reviseOfferAction,
      }}
    />
  );
}
