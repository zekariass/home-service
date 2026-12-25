import type { Schema } from "@home-service/api-client";

/*
 * The staff API of the request queue, request review and offer builder (P1.A2): booking.yaml's
 * /api/v1/admin/requests and /api/v1/admin/offers operations (contract P1.A0-C). Every operation
 * used here is implemented by the booking module (P1.A1a); the on-behalf ones (createRequestOnBehalf,
 * searchAdminRequests, updateAdminRequest, submitRequestOnBehalf, withdrawRequestOnBehalf) are
 * `x-implementation: planned` and not used by these screens. Request and response types come from
 * the generated client (@home-service/api-client). Used from server components and server actions
 * only: the base URL never reaches the browser (lib/api/config.ts).
 *
 * None of these operations takes an Idempotency-Key in the contract: each state change names the
 * `lockVersion` it read, so a repeated attempt is answered with 409 `concurrent-change` instead of
 * being applied twice.
 */

export type AdminRequest = Schema<"AdminRequest">;
export type AdminRequestSummary = Schema<"AdminRequestSummary">;
export type AdminRequestPage = Schema<"AdminRequestPage">;
export type AdminOffer = Schema<"AdminOffer">;
export type AdminOfferVersion = Schema<"AdminOfferVersion">;
export type AdminOfferPrice = Schema<"AdminOfferPrice">;
export type AdminOfferPriceLine = Schema<"AdminOfferPriceLine">;
export type AdminAnsweredForm = Schema<"AdminAnsweredForm">;
export type RequestStatus = Schema<"RequestStatus">;
export type OfferStatus = Schema<"OfferStatus">;
export type SlaKind = Schema<"SlaKind">;
export type Schedule = Schema<"Schedule">;
export type Weekday = Schema<"Weekday">;
export type AgreementKind = Schema<"AgreementKind">;
export type PriceCondition = Schema<"PriceCondition">;
export type ProviderArrangementKind = Schema<"ProviderArrangementKind">;
export type ServiceModel = Schema<"ServiceModel">;
export type OfferDraftInput = Schema<"OfferDraftInput">;
export type OfferDraftUpdate = Schema<"OfferDraftUpdate">;
export type InputError = Schema<"InputError">;

/** What the console knows about a refused request: its HTTP status, problem type and details. */
export interface ProblemInfo {
  /** The HTTP status, or null when the API could not be reached or answered something unreadable. */
  readonly status: number | null;
  /** The problem type (`urn:home-service:problem:…`), or null for `about:blank`. */
  readonly type: string | null;
  /** The list of what is wrong, for a 422 with `errors`. */
  readonly errors: readonly InputError[];
}

export type ApiResult<T> =
  | { readonly ok: true; readonly data: T; readonly correlationId: string | null }
  | { readonly ok: false; readonly problem: ProblemInfo; readonly correlationId: string | null };

const MARKET_CODE = /^[A-Z]{2}$/;
/** shared.yaml CorrelationId: 1 to 64 letters, digits or hyphens; anything else is dropped. */
const CORRELATION_ID = /^[0-9A-Za-z-]{1,64}$/;
export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** catalogue.yaml Code: a service or variant code. */
export const CODE = /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/;
/** booking.yaml Reference, for example RQ-4F7K-2M9X. */
export const REFERENCE = /^[A-Z]{2,4}-[0-9A-Z]{4}-[0-9A-Z]{4}$/;
/** booking.yaml Cursor: the API's opaque `nextCursor`, at most 200 characters. */
export const CURSOR = /^[\x21-\x7e]{1,200}$/;

export const REQUEST_STATUSES: readonly RequestStatus[] = [
  "DRAFT",
  "SUBMITTED",
  "UNDER_REVIEW",
  "CLARIFICATION_REQUIRED",
  "SHORTLISTING",
  "MEET_AND_GREET",
  "OFFERED",
  "ACCEPTED",
  "WITHDRAWN",
  "DECLINED",
  "EXPIRED",
];

function correlationIdOf(value: unknown): string | null {
  return typeof value === "string" && CORRELATION_ID.test(value) ? value : null;
}

function segment(value: string, what: string): string {
  if (!UUID.test(value)) throw new Error(`Not a ${what}: ${value.slice(0, 80)}`);
  return encodeURIComponent(value);
}

/** Reads a problem body (RFC 9457) without trusting it: only the fields the console uses, checked. */
export function problemFrom(status: number | null, body: unknown): ProblemInfo {
  const record = typeof body === "object" && body !== null ? (body as Record<string, unknown>) : {};
  const type = typeof record.type === "string" && record.type !== "about:blank" ? record.type : null;
  const errors = Array.isArray(record.errors)
    ? record.errors.flatMap((error: unknown) => {
        const entry = typeof error === "object" && error !== null ? (error as Record<string, unknown>) : {};
        return typeof entry.pointer === "string" && typeof entry.code === "string" ? [{ pointer: entry.pointer, code: entry.code }] : [];
      })
    : [];
  return { status, type, errors };
}

/** The queue's filters (listAdminRequests), already checked against the contract's formats. */
export interface QueueFilters {
  readonly status?: readonly RequestStatus[];
  readonly serviceCode?: string;
  readonly reference?: string;
  readonly cursor?: string;
  readonly limit?: number;
}

export interface BookingApiOptions {
  readonly baseUrl: string;
  /** The selected market, sent as X-Market (required by every staff operation). */
  readonly market: string;
  readonly fetch?: typeof fetch;
}

type Method = "GET" | "POST" | "PUT";

export interface BookingApi {
  listRequests(filters: QueueFilters): Promise<ApiResult<AdminRequestPage>>;
  getRequest(requestId: string): Promise<ApiResult<AdminRequest>>;
  startReview(requestId: string, input: Schema<"LockVersionInput">): Promise<ApiResult<AdminRequest>>;
  requestClarification(requestId: string, input: Schema<"ClarificationRequestInput">): Promise<ApiResult<AdminRequest>>;
  declineRequest(requestId: string, input: Schema<"ReasonInput">): Promise<ApiResult<AdminRequest>>;
  listRequestOffers(requestId: string): Promise<ApiResult<Schema<"AdminOfferList">>>;
  createOffer(requestId: string, input: OfferDraftInput): Promise<ApiResult<AdminOffer>>;
  getOffer(offerId: string): Promise<ApiResult<AdminOffer>>;
  updateOfferDraft(offerId: string, input: OfferDraftUpdate): Promise<ApiResult<AdminOffer>>;
  reviseOffer(offerId: string, input: Schema<"ReviseOfferInput">): Promise<ApiResult<AdminOffer>>;
  sendOffer(offerId: string, input: Schema<"AdminOfferVersionInput">): Promise<ApiResult<AdminOffer>>;
  withdrawOffer(offerId: string, input: Schema<"OfferWithdrawalInput">): Promise<ApiResult<AdminOffer>>;
}

/** The query string of the queue: repeated `status` (style form, explode), the others once. */
export function queueQuery(filters: QueueFilters): string {
  const query = new URLSearchParams();
  for (const status of filters.status ?? []) query.append("status", status);
  if (filters.serviceCode !== undefined) query.set("serviceCode", filters.serviceCode);
  if (filters.reference !== undefined) query.set("reference", filters.reference);
  if (filters.limit !== undefined) query.set("limit", String(filters.limit));
  if (filters.cursor !== undefined) query.set("cursor", filters.cursor);
  const text = query.toString();
  return text === "" ? "" : `?${text}`;
}

/**
 * The feature's typed client. Every request carries X-Market, and every state change's body
 * carries the lockVersion the page was rendered with (the inputs' types require it).
 */
export function createBookingApi({ baseUrl, market, fetch: fetchImpl = fetch }: BookingApiOptions): BookingApi {
  if (!MARKET_CODE.test(market)) throw new Error(`Not a market code: ${market}`);
  const root = baseUrl.replace(/\/+$/, "");

  async function call<T>(method: Method, path: string, body?: unknown): Promise<ApiResult<T>> {
    const headers: Record<string, string> = { Accept: "application/json, application/problem+json", "X-Market": market };
    if (body !== undefined) headers["Content-Type"] = "application/json";
    let response: Response;
    try {
      response = await fetchImpl(`${root}${path}`, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body),
        cache: "no-store",
      });
    } catch {
      return { ok: false, problem: problemFrom(null, null), correlationId: null };
    }
    let parsed: unknown = null;
    let readable = true;
    try {
      parsed = await response.json();
    } catch {
      readable = false;
    }
    const fromBody = typeof parsed === "object" && parsed !== null ? correlationIdOf((parsed as { correlationId?: unknown }).correlationId) : null;
    const correlationId = correlationIdOf(response.headers.get("X-Correlation-Id")) ?? (response.ok ? null : fromBody);
    if (!response.ok) return { ok: false, problem: problemFrom(response.status, parsed), correlationId };
    if (!readable) return { ok: false, problem: problemFrom(null, null), correlationId };
    return { ok: true, data: parsed as T, correlationId };
  }

  const request = (id: string) => `/api/v1/admin/requests/${segment(id, "request ID")}`;
  const offer = (id: string) => `/api/v1/admin/offers/${segment(id, "offer ID")}`;

  return {
    listRequests: (filters) => call("GET", `/api/v1/admin/requests${queueQuery(filters)}`),
    getRequest: (id) => call("GET", request(id)),
    startReview: (id, body) => call("POST", `${request(id)}/review`, body),
    requestClarification: (id, body) => call("POST", `${request(id)}/clarification-request`, body),
    declineRequest: (id, body) => call("POST", `${request(id)}/decline`, body),
    listRequestOffers: (id) => call("GET", `${request(id)}/offers`),
    createOffer: (id, body) => call("POST", `${request(id)}/offers`, body),
    getOffer: (id) => call("GET", offer(id)),
    updateOfferDraft: (id, body) => call("PUT", `${offer(id)}/draft`, body),
    reviseOffer: (id, body) => call("POST", `${offer(id)}/revisions`, body),
    sendOffer: (id, body) => call("POST", `${offer(id)}/sending`, body),
    withdrawOffer: (id, body) => call("POST", `${offer(id)}/withdrawal`, body),
  };
}
