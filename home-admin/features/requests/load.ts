import type { AdminOffer, AdminRequest, AdminRequestSummary, ApiResult, BookingApi, QueueFilters, RequestStatus } from "./api";
import { CURSOR, REFERENCE, UUID } from "./api";

/*
 * The data of each page, loaded through the feature's client and handed to the views as a state:
 * loaded, or failed with the API's correlation ID (the States page's error state). The page
 * components do the request-time work; these functions only call the API, so the tests run them
 * with a fake `fetch`.
 */

export type Failure = { readonly kind: "failed"; readonly status: number | null; readonly correlationId: string | null };

function failure(result: Extract<ApiResult<unknown>, { ok: false }>): Failure {
  return { kind: "failed", status: result.problem.status, correlationId: result.correlationId };
}

/**
 * The queue's tabs: the API's default (every open request: SUBMITTED, UNDER_REVIEW,
 * CLARIFICATION_REQUIRED and OFFERED, booking.yaml listAdminRequests), each of those statuses on
 * its own, and EXPIRED (offers that lapsed, which staff can revise).
 */
export const QUEUE_TABS = ["open", "SUBMITTED", "UNDER_REVIEW", "CLARIFICATION_REQUIRED", "OFFERED", "EXPIRED"] as const;
export type QueueTab = (typeof QUEUE_TABS)[number];

export interface QueueParams {
  readonly tab: QueueTab;
  readonly reference: string | null;
  /** A reference typed in the search box that is not one (shown as a field error, nothing sent). */
  readonly invalidReference: string | null;
  readonly cursor: string | null;
}

type SearchParams = Readonly<Record<string, string | string[] | undefined>>;

function single(value: string | string[] | undefined): string | undefined {
  return Array.isArray(value) ? value[0] : value;
}

/** The queue page's query string, checked against the contract's formats before it reaches the API. */
export function queueParams(searchParams: SearchParams): QueueParams {
  const tabValue = single(searchParams.tab);
  const tab = QUEUE_TABS.find((candidate) => candidate === tabValue) ?? "open";
  const typed = single(searchParams.reference)?.trim().toUpperCase() ?? "";
  const cursorValue = single(searchParams.cursor) ?? "";
  return {
    tab,
    reference: REFERENCE.test(typed) ? typed : null,
    invalidReference: typed !== "" && !REFERENCE.test(typed) ? typed.slice(0, 40) : null,
    cursor: CURSOR.test(cursorValue) ? cursorValue : null,
  };
}

/** The API filters of a queue page. A reference finds that request in any status (contract). */
export function queueFilters(params: QueueParams): QueueFilters {
  const filters: { status?: RequestStatus[]; reference?: string; cursor?: string } = {};
  if (params.reference !== null) filters.reference = params.reference;
  else if (params.tab !== "open") filters.status = [params.tab];
  if (params.cursor !== null) filters.cursor = params.cursor;
  return filters;
}

export type QueueState =
  | Failure
  | { readonly kind: "loaded"; readonly items: readonly AdminRequestSummary[]; readonly nextCursor: string | null };

export async function loadQueue(api: BookingApi, params: QueueParams): Promise<QueueState> {
  if (params.invalidReference !== null) return { kind: "loaded", items: [], nextCursor: null };
  const result = await api.listRequests(queueFilters(params));
  if (!result.ok) return failure(result);
  const next = result.data.nextCursor;
  return { kind: "loaded", items: result.data.items, nextCursor: next !== undefined && CURSOR.test(next) ? next : null };
}

export type RequestState =
  | Failure
  | {
      readonly kind: "loaded";
      readonly request: AdminRequest;
      /** The request's offer (at most one, booking.yaml Q15), with every version, or null. */
      readonly offer: AdminOffer | null;
      /** Why the offer could not be read, when the request could. */
      readonly offerFailure: Failure | null;
    };

/** One request for review, with its offer. A request ID that is not a UUID is answered as not found. */
export async function loadRequest(api: BookingApi, requestId: string): Promise<RequestState> {
  if (!UUID.test(requestId)) return { kind: "failed", status: 404, correlationId: null };
  const [request, offers] = await Promise.all([api.getRequest(requestId), api.listRequestOffers(requestId)]);
  if (!request.ok) return failure(request);
  if (!offers.ok) return { kind: "loaded", request: request.data, offer: null, offerFailure: failure(offers) };
  return { kind: "loaded", request: request.data, offer: offers.data.items[0] ?? null, offerFailure: null };
}
