import type { Schema } from "@home-service/api-client";

import { problemFrom, type ApiResult, UUID } from "@/features/requests/api";

/*
 * The staff API of the contact panel and the follow-up tasks (P1.G1-2): communications.yaml's
 * /api/v1/admin/contacts, /api/v1/admin/follow-up-tasks and /api/v1/admin/timelines operations,
 * implemented by P1.G1-1, and identity's getCurrentPrincipal for "my tasks". Types come from the
 * generated client. Used from server components and server actions only: the base URL never
 * reaches the browser (lib/api/config.ts). Free text (summaries, next actions, notes) goes in
 * request bodies only, never in a URL, and is never logged.
 */

export type { ApiResult, ProblemInfo } from "@/features/requests/api";

export type RecordType = Schema<"RecordType">;
export type RecordRef = Schema<"RecordRef">;
export type Contact = Schema<"Contact">;
export type ContactPage = Schema<"ContactPage">;
export type ContactInput = Schema<"ContactInput">;
export type ContactChannel = Schema<"ContactChannel">;
export type ContactDirection = Schema<"ContactDirection">;
export type ContactOutcome = Schema<"ContactOutcome">;
export type ContactParticipant = Schema<"ContactParticipant">;
export type FollowUpTask = Schema<"FollowUpTask">;
export type FollowUpTaskPage = Schema<"FollowUpTaskPage">;
export type TimelineItem = Schema<"TimelineItem">;
export type TimelinePage = Schema<"TimelinePage">;
export type Principal = Schema<"Principal">;
export type InputError = Schema<"InputError">;

export const RECORD_TYPES: readonly RecordType[] = [
  "booking.request",
  "scheduling.agreement",
  "scheduling.occurrence",
  "assignment.assignment",
  "billing.invoice",
  "provider.provider",
  "customer.customer",
  "support.case",
];
export const CHANNELS: readonly ContactChannel[] = ["PHONE", "SMS", "WHATSAPP", "TELEGRAM", "EMAIL", "IN_PERSON", "NOTE"];
export const DIRECTIONS: readonly ContactDirection[] = ["OUTBOUND", "INBOUND"];
export const OUTCOMES: readonly ContactOutcome[] = [
  "REACHED",
  "NO_ANSWER",
  "BUSY",
  "CALL_BACK_REQUESTED",
  "PROVIDER_ACCEPTED",
  "PROVIDER_DECLINED",
  "CLARIFICATION_NEEDED",
  "ESCALATED",
  "RESOLVED",
];

/** booking.yaml Cursor: the API's opaque `nextCursor`, at most 200 characters. */
export const CURSOR = /^[\x21-\x7e]{1,200}$/;
/** fulfilment.yaml IdempotencyKey. */
export const IDEMPOTENCY_KEY = /^[A-Za-z0-9-]{16,64}$/;
const MARKET_CODE = /^[A-Z]{2}$/;
const CORRELATION_ID = /^[0-9A-Za-z-]{1,64}$/;

export function isRecordType(value: unknown): value is RecordType {
  return typeof value === "string" && (RECORD_TYPES as readonly string[]).includes(value);
}

export interface TaskFilters {
  readonly ownerId?: string;
  readonly overdue?: boolean;
  readonly cursor?: string;
}

export interface CommunicationsApi {
  listContacts(record: RecordRef, cursor?: string): Promise<ApiResult<ContactPage>>;
  logContact(input: ContactInput, idempotencyKey: string): Promise<ApiResult<Contact>>;
  getTimeline(record: RecordRef, cursor?: string): Promise<ApiResult<TimelinePage>>;
  listTasks(filters: TaskFilters): Promise<ApiResult<FollowUpTaskPage>>;
  completeTask(taskId: string, input: Schema<"FollowUpTaskCompletionInput">): Promise<ApiResult<FollowUpTask>>;
  reassignTask(taskId: string, input: Schema<"FollowUpTaskReassignmentInput">): Promise<ApiResult<FollowUpTask>>;
  currentPrincipal(): Promise<ApiResult<Principal>>;
}

export interface CommunicationsApiOptions {
  readonly baseUrl: string;
  /** The selected market, sent as X-Market (required by every staff operation). */
  readonly market: string;
  readonly fetch?: typeof fetch;
}

function correlationIdOf(value: unknown): string | null {
  return typeof value === "string" && CORRELATION_ID.test(value) ? value : null;
}

function uuid(value: string, what: string): string {
  if (!UUID.test(value)) throw new Error(`Not a ${what}`);
  return encodeURIComponent(value);
}

function recordType(value: string): string {
  if (!isRecordType(value)) throw new Error("Not a record type");
  return value;
}

/** The feature's typed client. Every request carries X-Market; the two creations carry their Idempotency-Key. */
export function createCommunicationsApi({ baseUrl, market, fetch: fetchImpl = fetch }: CommunicationsApiOptions): CommunicationsApi {
  if (!MARKET_CODE.test(market)) throw new Error(`Not a market code: ${market}`);
  const root = baseUrl.replace(/\/+$/, "");

  async function call<T>(method: "GET" | "POST", path: string, body?: unknown, extra: Record<string, string> = {}): Promise<ApiResult<T>> {
    const headers: Record<string, string> = { Accept: "application/json, application/problem+json", "X-Market": market, ...extra };
    if (body !== undefined) headers["Content-Type"] = "application/json";
    let response: Response;
    try {
      response = await fetchImpl(`${root}${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), cache: "no-store" });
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

  function query(values: Record<string, string | undefined>): string {
    const params = new URLSearchParams();
    for (const [name, value] of Object.entries(values)) if (value !== undefined) params.set(name, value);
    const text = params.toString();
    return text === "" ? "" : `?${text}`;
  }

  const task = (id: string) => `/api/v1/admin/follow-up-tasks/${uuid(id, "task ID")}`;

  return {
    listContacts: (record, cursor) =>
      call("GET", `/api/v1/admin/contacts${query({ recordType: recordType(record.recordType), recordId: uuid(record.recordId, "record ID"), cursor })}`),
    logContact: (input, key) => {
      if (!IDEMPOTENCY_KEY.test(key)) throw new Error("Not an idempotency key");
      return call("POST", "/api/v1/admin/contacts", input, { "Idempotency-Key": key });
    },
    getTimeline: (record, cursor) =>
      call("GET", `/api/v1/admin/timelines/${encodeURIComponent(recordType(record.recordType))}/${uuid(record.recordId, "record ID")}${query({ cursor })}`),
    listTasks: (filters) =>
      call(
        "GET",
        `/api/v1/admin/follow-up-tasks${query({
          ownerId: filters.ownerId === undefined ? undefined : uuid(filters.ownerId, "staff user ID"),
          overdue: filters.overdue === true ? "true" : undefined,
          cursor: filters.cursor,
        })}`,
      ),
    completeTask: (id, input) => call("POST", `${task(id)}/completion`, input),
    reassignTask: (id, input) => call("POST", `${task(id)}/owner`, input),
    currentPrincipal: () => call("GET", "/api/v1/auth/me"),
  };
}
