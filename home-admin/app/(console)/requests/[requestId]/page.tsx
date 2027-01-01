import { ContactPanel } from "@/features/contacts/ContactPanel";
import { loadPanel, panelParams } from "@/features/contacts/load";
import { localInputValue } from "@/features/contacts/time";
import { loadRequest } from "@/features/requests/load";
import { ContextProblem } from "@/features/requests/QueueView";
import { RequestView } from "@/features/requests/RequestView";
import { getStaffSession } from "@/lib/session/session";

import { logContactAction } from "../../follow-up-tasks/actions";
import { contactsContext } from "../../follow-up-tasks/_lib/context";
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

export default async function RequestReviewPage({ params, searchParams }: PageProps<"/requests/[requestId]">) {
  const { requestId } = await params;
  const { locale, context } = await requestsRequest();
  if (context.kind !== "ready") return <ContextProblem locale={locale} kind={context.kind} />;
  const state = await loadRequest(context.api, requestId);
  const renderedAt = new Date().getTime();
  // The request's contact panel (P1.G1-2): its timeline, communication log and "Log a contact",
  // each shown only with its communications permission.
  const session = await getStaffSession();
  const contacts = state.kind === "loaded" && session !== null ? await contactsContext(session) : null;
  const record = state.kind === "loaded" ? ({ recordType: "booking.request", recordId: state.request.id } as const) : null;
  const panel = panelParams(await searchParams);
  const panelState = contacts?.kind === "ready" && record !== null ? await loadPanel(contacts.api, record, panel, contacts.abilities) : null;
  return (
    <>
      <RequestView
        locale={locale}
        state={state}
        abilities={context.abilities}
        market={context.market}
        renderedAt={renderedAt}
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
      {state.kind === "loaded" && record !== null && contacts?.kind === "ready" && panelState !== null ? (
        <ContactPanel
          locale={locale}
          record={record}
          market={contacts.market}
          abilities={contacts.abilities}
          state={panelState}
          params={panel}
          basePath={`/requests/${state.request.id}`}
          participants={[{ type: "CUSTOMER", id: state.request.customerId }]}
          occurredAtDefault={localInputValue(renderedAt, contacts.market.timeZone)}
          logContact={logContactAction}
        />
      ) : null}
    </>
  );
}
