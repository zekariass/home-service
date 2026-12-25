/*
 * The website's HTTP access to the home-service API, used only on the website's server (server
 * components, server actions and proxy.ts): the browser never calls the API and never sees a token.
 * Request and response types come from @home-service/api-client (the contract). No
 * `import "server-only"`: proxy.ts uses this module too; nothing here is a secret by itself.
 *
 * Personal data never reaches a log: a failed call logs its operation name, status and correlation
 * ID only, never a URL with values, a request body or a response body.
 */

/** One problem of a 422 InvalidInputProblem: a JSON pointer into the request body and a stable code. */
export interface InputError {
  readonly pointer: string;
  readonly code: string;
}

/** What the website needs from an RFC 9457 problem (shared.yaml Problem), never its English texts. */
export interface ApiProblem {
  /** The HTTP status, or null when the API could not be reached or answered something unreadable. */
  readonly status: number | null;
  /** The problem type, for example `urn:home-service:problem:step-up-required`; null for about:blank. */
  readonly type: string | null;
  /** The API's correlation ID, shown to the customer as an error reference. */
  readonly correlationId: string | null;
  /** Retry-After in seconds (429), or null. */
  readonly retryAfterSeconds: number | null;
  /** The input errors of a 422, or an empty list. */
  readonly errors: readonly InputError[];
}

export type ApiResult<T> =
  | { readonly ok: true; readonly status: number; readonly data: T; readonly correlationId: string | null }
  | { readonly ok: false; readonly problem: ApiProblem };

export const PROBLEM_TYPES = {
  stepUpRequired: "urn:home-service:problem:step-up-required",
  concurrentChange: "urn:home-service:problem:concurrent-change",
  customerStateConflict: "urn:home-service:problem:customer-state-conflict",
  idempotencyInProgress: "urn:home-service:problem:idempotency-request-in-progress",
  idempotencyKeyReused: "urn:home-service:problem:idempotency-key-reused",
} as const;

export interface ApiConnection {
  readonly baseUrl: string;
  readonly fetch?: typeof fetch;
}

export interface ApiRequest {
  /** The contract's operationId, for logs. */
  readonly operation: string;
  readonly method: "GET" | "POST" | "PATCH" | "DELETE";
  /** The path with its parameters already filled in and encoded. */
  readonly path: string;
  /** The market code sent as X-Market (shared.yaml), or null for none. */
  readonly market: string | null;
  readonly accessToken?: string;
  readonly body?: unknown;
  readonly idempotencyKey?: string;
}

const MARKET_CODE = /^[A-Z]{2}$/;
/** shared.yaml CorrelationId: 1 to 64 letters, digits or hyphens. Anything else is dropped. */
const CORRELATION_ID = /^[0-9A-Za-z-]{1,64}$/;
/** fulfilment.yaml IdempotencyKey. */
export const IDEMPOTENCY_KEY = /^[A-Za-z0-9-]{16,64}$/;

export function correlationIdFrom(headers: Pick<Headers, "get">): string | null {
  const value = headers.get("X-Correlation-Id");
  return value !== null && CORRELATION_ID.test(value) ? value : null;
}

/** Retry-After as whole seconds; HTTP dates and nonsense are ignored (identity sends seconds). */
export function retryAfterFrom(headers: Pick<Headers, "get">): number | null {
  const value = headers.get("Retry-After")?.trim();
  if (value === undefined || !/^\d{1,9}$/.test(value)) return null;
  const seconds = Number(value);
  return seconds >= 1 ? seconds : null;
}

function inputErrorsOf(body: unknown): InputError[] {
  if (typeof body !== "object" || body === null) return [];
  const errors = (body as { errors?: unknown }).errors;
  if (!Array.isArray(errors)) return [];
  return errors.flatMap((error: unknown) => {
    if (typeof error !== "object" || error === null) return [];
    const { pointer, code } = error as { pointer?: unknown; code?: unknown };
    return typeof pointer === "string" && typeof code === "string" ? [{ pointer, code }] : [];
  });
}

function problemTypeOf(body: unknown): string | null {
  if (typeof body !== "object" || body === null) return null;
  const type = (body as { type?: unknown }).type;
  return typeof type === "string" && type !== "about:blank" ? type : null;
}

const unreachable: ApiProblem = { status: null, type: null, correlationId: null, retryAfterSeconds: null, errors: [] };

/** Calls one API operation. Never throws for an HTTP or network failure: it returns the problem. */
export async function callApi<T>(connection: ApiConnection, request: ApiRequest): Promise<ApiResult<T>> {
  if (request.market !== null && !MARKET_CODE.test(request.market)) {
    throw new Error(`Not a market code: ${request.market}`);
  }
  if (request.idempotencyKey !== undefined && !IDEMPOTENCY_KEY.test(request.idempotencyKey)) {
    throw new Error("Not an idempotency key");
  }
  const headers: Record<string, string> = { Accept: "application/json, application/problem+json" };
  if (request.market !== null) headers["X-Market"] = request.market;
  if (request.accessToken !== undefined) headers.Authorization = `Bearer ${request.accessToken}`;
  if (request.idempotencyKey !== undefined) headers["Idempotency-Key"] = request.idempotencyKey;
  if (request.body !== undefined) headers["Content-Type"] = "application/json";

  const fetchImpl = connection.fetch ?? fetch;
  let response: Response;
  try {
    response = await fetchImpl(`${connection.baseUrl}${request.path}`, {
      method: request.method,
      headers,
      body: request.body === undefined ? undefined : JSON.stringify(request.body),
      cache: "no-store",
      redirect: "error",
    });
  } catch {
    console.warn(`[api] ${request.operation}: the API could not be reached`);
    return { ok: false, problem: unreachable };
  }
  const correlationId = correlationIdFrom(response.headers);
  const text = await response.text().catch(() => "");
  let body: unknown = undefined;
  if (text.length > 0) {
    try {
      body = JSON.parse(text);
    } catch {
      body = undefined;
    }
  }
  if (!response.ok) {
    if (response.status >= 500) {
      console.warn(`[api] ${request.operation}: ${response.status} (correlation ${correlationId ?? "none"})`);
    }
    return {
      ok: false,
      problem: {
        status: response.status,
        type: problemTypeOf(body),
        correlationId,
        retryAfterSeconds: retryAfterFrom(response.headers),
        errors: response.status === 422 ? inputErrorsOf(body) : [],
      },
    };
  }
  if (response.status !== 204 && body === undefined) {
    console.warn(`[api] ${request.operation}: ${response.status} with an unreadable body (correlation ${correlationId ?? "none"})`);
    return { ok: false, problem: { ...unreachable, correlationId } };
  }
  return { ok: true, status: response.status, data: body as T, correlationId };
}
