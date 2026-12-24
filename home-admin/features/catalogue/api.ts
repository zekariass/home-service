import type { Schema } from "@home-service/api-client";

/*
 * The admin API of the cleaning service and price screen (P0.29c): catalogue.yaml's admin service
 * and form version operations and pricing.yaml's price book versions (contract P0.29b). Every one
 * of them is `x-implementation: planned`: until the backend exists, Admin runs against the
 * contract mock (`npm run contract:mock`). Request and response types come from the generated
 * client (@home-service/api-client). Used from server components and server actions only: the
 * base URL never reaches the browser (lib/api/config.ts).
 */

export type AdminService = Schema<"AdminCatalogueService">;
export type AdminServiceSummary = Schema<"AdminCatalogueServiceSummary">;
export type AdminServiceText = Schema<"AdminCatalogueText">;
export type FormVersionSummary = Schema<"AdminServiceFormVersionSummary">;
export type FormVersion = Schema<"AdminServiceFormVersion">;
export type FormDefinition = Schema<"form-definition.schema">;
export type PriceBookVersionSummary = Schema<"AdminPriceBookVersionSummary">;
export type PriceBookVersion = Schema<"AdminPriceBookVersion">;
export type PriceBookContent = Schema<"AdminPriceBookContent">;
export type PriceRule = Schema<"AdminPriceRule">;
export type PriceTestCase = Schema<"AdminPriceTestCase">;
export type PriceTestRun = Schema<"AdminPriceTestRun">;
export type PriceTestCaseResult = Schema<"AdminPriceTestCaseResult">;
export type PriceLine = Schema<"OfferPriceLine">;
export type VersionStatus = Schema<"AdminConfigVersionStatus">;
export type InputError = Schema<"InputError">;

/** What the console knows about a refused request: its HTTP status, problem type and details. */
export interface ProblemInfo {
  /** The HTTP status, or null when the API could not be reached or answered something unreadable. */
  readonly status: number | null;
  /** The problem type (`urn:home-service:problem:…`), or null for `about:blank`. */
  readonly type: string | null;
  /** The list of what is wrong, for a 422 with `errors`. */
  readonly errors: readonly InputError[];
  /** The test run of a 422 `price-test-cases-failed`. */
  readonly testRun: PriceTestRun | null;
}

export type ApiResult<T> =
  | { readonly ok: true; readonly data: T; readonly correlationId: string | null }
  | { readonly ok: false; readonly problem: ProblemInfo; readonly correlationId: string | null };

/** The contract's Idempotency-Key format (fulfilment.yaml IdempotencyKey). */
export const IDEMPOTENCY_KEY = /^[A-Za-z0-9-]{16,64}$/;

const MARKET_CODE = /^[A-Z]{2}$/;
/** shared.yaml CorrelationId: 1 to 64 letters, digits or hyphens; anything else is dropped. */
const CORRELATION_ID = /^[0-9A-Za-z-]{1,64}$/;
/** catalogue.yaml Code, the shape of a service code in a path. */
const CODE = /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/;
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function correlationIdOf(value: unknown): string | null {
  return typeof value === "string" && CORRELATION_ID.test(value) ? value : null;
}

function segment(value: string, pattern: RegExp, what: string): string {
  if (!pattern.test(value)) throw new Error(`Not a ${what}: ${value.slice(0, 80)}`);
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
  const testRun = typeof record.testRun === "object" && record.testRun !== null && Array.isArray((record.testRun as { results?: unknown }).results)
    ? (record.testRun as PriceTestRun)
    : null;
  return { status, type, errors, testRun };
}

export interface CatalogueApiOptions {
  readonly baseUrl: string;
  /** The selected market, sent as X-Market (required by every admin operation). */
  readonly market: string;
  readonly fetch?: typeof fetch;
}

type Method = "GET" | "POST" | "PUT";

interface RequestOptions {
  readonly body?: unknown;
  /** Required by the operations that take an Idempotency-Key; one per user action, reused on retry. */
  readonly idempotencyKey?: string;
}

export interface CatalogueApi {
  listServices(): Promise<ApiResult<Schema<"AdminCatalogueServiceList">>>;
  getService(serviceCode: string): Promise<ApiResult<AdminService>>;
  listFormVersions(serviceCode: string): Promise<ApiResult<Schema<"AdminServiceFormVersionList">>>;
  getFormVersion(serviceCode: string, versionId: string): Promise<ApiResult<FormVersion>>;
  createFormDraft(serviceCode: string, input: Schema<"AdminServiceFormDraftInput">, idempotencyKey: string): Promise<ApiResult<FormVersion>>;
  updateFormDraft(serviceCode: string, versionId: string, input: Schema<"AdminServiceFormDraftUpdate">): Promise<ApiResult<FormVersion>>;
  publishFormVersion(serviceCode: string, versionId: string, input: Schema<"AdminServiceFormPublication">, idempotencyKey: string): Promise<ApiResult<FormVersion>>;
  discardFormDraft(serviceCode: string, versionId: string, input: Schema<"AdminServiceFormDiscard">, idempotencyKey: string): Promise<ApiResult<FormVersion>>;
  listPriceBookVersions(serviceCode: string): Promise<ApiResult<Schema<"AdminPriceBookVersionList">>>;
  getPriceBookVersion(serviceCode: string, versionId: string): Promise<ApiResult<PriceBookVersion>>;
  createPriceBookDraft(serviceCode: string, input: Schema<"AdminPriceBookDraftInput">, idempotencyKey: string): Promise<ApiResult<PriceBookVersion>>;
  updatePriceBookDraft(serviceCode: string, versionId: string, input: Schema<"AdminPriceBookDraftUpdate">): Promise<ApiResult<PriceBookVersion>>;
  runPriceTestCases(serviceCode: string, versionId: string): Promise<ApiResult<PriceTestRun>>;
  submitPriceBookVersion(serviceCode: string, versionId: string, input: Schema<"AdminPriceBookSubmission">, idempotencyKey: string): Promise<ApiResult<PriceBookVersion>>;
  withdrawPriceBookVersion(serviceCode: string, versionId: string, input: Schema<"AdminPriceBookWithdrawal">, idempotencyKey: string): Promise<ApiResult<PriceBookVersion>>;
  decidePriceBookVersion(serviceCode: string, versionId: string, input: Schema<"AdminPriceBookDecision">, idempotencyKey: string): Promise<ApiResult<PriceBookVersion>>;
  discardPriceBookDraft(serviceCode: string, versionId: string, input: Schema<"AdminPriceBookDiscard">, idempotencyKey: string): Promise<ApiResult<PriceBookVersion>>;
  cancelPriceBookVersion(serviceCode: string, versionId: string, input: Schema<"AdminPriceBookCancellation">, idempotencyKey: string): Promise<ApiResult<PriceBookVersion>>;
}

/**
 * The feature's typed client. Every request carries X-Market; mutations that the contract gives
 * an Idempotency-Key carry the key the caller passes (the user action's key, the same on a retry),
 * and every mutation's body carries the lockVersion the editor read (the inputs' types require it).
 */
export function createCatalogueApi({ baseUrl, market, fetch: fetchImpl = fetch }: CatalogueApiOptions): CatalogueApi {
  if (!MARKET_CODE.test(market)) throw new Error(`Not a market code: ${market}`);
  const root = baseUrl.replace(/\/+$/, "");

  async function call<T>(method: Method, path: string, options: RequestOptions = {}): Promise<ApiResult<T>> {
    const headers: Record<string, string> = { Accept: "application/json, application/problem+json", "X-Market": market };
    if (options.body !== undefined) headers["Content-Type"] = "application/json";
    if (options.idempotencyKey !== undefined) {
      if (!IDEMPOTENCY_KEY.test(options.idempotencyKey)) throw new Error("Not an idempotency key");
      headers["Idempotency-Key"] = options.idempotencyKey;
    }
    let response: Response;
    try {
      response = await fetchImpl(`${root}${path}`, {
        method,
        headers,
        body: options.body === undefined ? undefined : JSON.stringify(options.body),
        cache: "no-store",
      });
    } catch {
      return { ok: false, problem: problemFrom(null, null), correlationId: null };
    }
    let body: unknown = null;
    let readable = true;
    try {
      body = await response.json();
    } catch {
      readable = false;
    }
    const fromBody = typeof body === "object" && body !== null ? correlationIdOf((body as { correlationId?: unknown }).correlationId) : null;
    const correlationId = correlationIdOf(response.headers.get("X-Correlation-Id")) ?? (response.ok ? null : fromBody);
    if (!response.ok) return { ok: false, problem: problemFrom(response.status, body), correlationId };
    if (!readable) return { ok: false, problem: problemFrom(null, null), correlationId };
    return { ok: true, data: body as T, correlationId };
  }

  const service = (code: string) => `/api/v1/admin/catalogue/services/${segment(code, CODE, "service code")}`;
  const form = (code: string, id: string) => `${service(code)}/form-versions/${segment(id, UUID, "version ID")}`;
  const book = (code: string) => `/api/v1/admin/pricing/price-books/${segment(code, CODE, "service code")}/versions`;
  const bookVersion = (code: string, id: string) => `${book(code)}/${segment(id, UUID, "version ID")}`;

  return {
    listServices: () => call("GET", "/api/v1/admin/catalogue/services"),
    getService: (code) => call("GET", service(code)),
    listFormVersions: (code) => call("GET", `${service(code)}/form-versions`),
    getFormVersion: (code, id) => call("GET", form(code, id)),
    createFormDraft: (code, body, idempotencyKey) => call("POST", `${service(code)}/form-versions`, { body, idempotencyKey }),
    updateFormDraft: (code, id, body) => call("PUT", form(code, id), { body }),
    publishFormVersion: (code, id, body, idempotencyKey) => call("POST", `${form(code, id)}/publication`, { body, idempotencyKey }),
    discardFormDraft: (code, id, body, idempotencyKey) => call("POST", `${form(code, id)}/discard`, { body, idempotencyKey }),
    listPriceBookVersions: (code) => call("GET", book(code)),
    getPriceBookVersion: (code, id) => call("GET", bookVersion(code, id)),
    createPriceBookDraft: (code, body, idempotencyKey) => call("POST", book(code), { body, idempotencyKey }),
    updatePriceBookDraft: (code, id, body) => call("PUT", bookVersion(code, id), { body }),
    runPriceTestCases: (code, id) => call("POST", `${bookVersion(code, id)}/test-runs`),
    submitPriceBookVersion: (code, id, body, idempotencyKey) => call("POST", `${bookVersion(code, id)}/submission`, { body, idempotencyKey }),
    withdrawPriceBookVersion: (code, id, body, idempotencyKey) => call("POST", `${bookVersion(code, id)}/withdrawal`, { body, idempotencyKey }),
    decidePriceBookVersion: (code, id, body, idempotencyKey) => call("POST", `${bookVersion(code, id)}/decision`, { body, idempotencyKey }),
    discardPriceBookDraft: (code, id, body, idempotencyKey) => call("POST", `${bookVersion(code, id)}/discard`, { body, idempotencyKey }),
    cancelPriceBookVersion: (code, id, body, idempotencyKey) => call("POST", `${bookVersion(code, id)}/cancellation`, { body, idempotencyKey }),
  };
}
