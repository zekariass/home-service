import type { Schema } from "@home-service/api-client";

/*
 * The admin API of market set-up (P1.Y2): the "MARKET SET-UP IN ADMIN" operations of
 * contracts/openapi/modules/markets.yaml (contract P1.Y0-C). Every one of them is
 * `x-implementation: planned`: until P1.Y1 implements them, Admin runs against the contract mock
 * (`npm run contract:mock`). Request and response types come from the generated client
 * (@home-service/api-client). Used from server components and server actions only: the base URL
 * never reaches the browser (lib/api/config.ts).
 *
 * The market is addressed by its code in the path, and its permissions are checked there; the
 * optional X-Market header is not sent (it would have to name the same market, markets.yaml
 * AUDIENCES AND PATHS), so these screens also reach DRAFT markets, which the market switcher does
 * not list.
 */

export type AdminMarket = Schema<"AdminMarket">;
export type AdminMarketList = Schema<"AdminMarketList">;
export type AdminMarketInput = Schema<"AdminMarketInput">;
export type MarketStatus = Schema<"MarketStatus">;
export type Currency = Schema<"Currency">;
export type Language = Schema<"Language">;
export type MarketPack = Schema<"AdminMarketPack">;
export type MarketPackItem = Schema<"AdminMarketPackItem">;
export type MarketPackItemCode = Schema<"MarketPackItemCode">;
export type MarketPackFailure = Schema<"AdminMarketPackFailure">;
export type MarketSettings = Schema<"AdminMarketSettings">;
export type SettingsSection = Schema<"AdminMarketSettingsSection">;
export type SettingsVersionSummary = Schema<"AdminMarketSettingsVersionSummary">;
export type SettingsVersion = Schema<"AdminMarketSettingsVersion">;
export type SettingsContent = Schema<"MarketSettingsContent">;
export type SettingsReference = Schema<"AdminSettingsReference">;
export type PaymentsContent = Schema<"PaymentsSettingsContent">;
export type PayoutsContent = Schema<"PayoutsSettingsContent">;
export type MessagingContent = Schema<"MessagingSettingsContent">;
export type SecretReference = Schema<"SecretReference">;
export type VersionStatus = Schema<"AdminConfigVersionStatus">;
export type City = Schema<"AdminCity">;
export type SubCity = Schema<"AdminSubCity">;
export type CoverageZone = Schema<"AdminCoverageZone">;
export type ZoneBoundary = Schema<"AdminCoverageZoneInput">["boundary"];
export type MarketText = Schema<"AdminMarketText">;
export type IntegrationAdapter = Schema<"AdminIntegrationAdapter">;
export type TranslationStatus = Schema<"AdminMarketTranslationStatus">;
export type GoLiveRequest = Schema<"AdminGoLiveRequest">;
export type GoLiveRequestList = Schema<"AdminGoLiveRequestList">;
export type GoLiveStatus = Schema<"GoLiveRequestStatus">;
export type InputError = Schema<"InputError">;

/** What the console knows about a refused request: its HTTP status, problem type and details. */
export interface ProblemInfo {
  /** The HTTP status, or null when the API could not be reached or answered something unreadable. */
  readonly status: number | null;
  /** The problem type (`urn:home-service:problem:…`), or null for `about:blank`. */
  readonly type: string | null;
  /** The list of what is wrong, for a 422 with `errors`. */
  readonly errors: readonly InputError[];
  /** The Market Pack items not done, for a 409 `market-pack-incomplete` (MarketPackIncompleteProblem). */
  readonly items: readonly string[];
}

export type ApiResult<T> =
  | { readonly ok: true; readonly data: T; readonly correlationId: string | null }
  | { readonly ok: false; readonly problem: ProblemInfo; readonly correlationId: string | null };

/** The contract's Idempotency-Key format (fulfilment.yaml IdempotencyKey). */
export const IDEMPOTENCY_KEY = /^[A-Za-z0-9-]{16,64}$/;
export const MARKET_CODE = /^[A-Z]{2}$/;
/** markets.yaml SettingsSectionCode. */
export const SECTION_CODE = /^[a-z][a-z0-9-]{1,39}$/;
export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** markets.yaml MarketPackFingerprint. */
export const FINGERPRINT = /^[0-9a-f]{64}$/;
/** shared.yaml CorrelationId: 1 to 64 letters, digits or hyphens; anything else is dropped. */
const CORRELATION_ID = /^[0-9A-Za-z-]{1,64}$/;
const ITEM_CODE = /^[A-Z][A-Z_]{1,60}$/;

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
  const items = Array.isArray(record.items) ? record.items.filter((item): item is string => typeof item === "string" && ITEM_CODE.test(item)) : [];
  return { status, type, errors, items };
}

export interface MarketSetupApiOptions {
  readonly baseUrl: string;
  readonly fetch?: typeof fetch;
}

type Method = "GET" | "POST" | "PUT";

interface RequestOptions {
  readonly body?: unknown;
  /** Required by the operations that take an Idempotency-Key; one per user action, reused on retry. */
  readonly idempotencyKey?: string;
}

export interface MarketSetupApi {
  listCurrencies(): Promise<ApiResult<Schema<"CurrencyList">>>;
  listLanguages(): Promise<ApiResult<Schema<"LanguageList">>>;
  listMarkets(status?: MarketStatus): Promise<ApiResult<AdminMarketList>>;
  createMarket(input: AdminMarketInput, idempotencyKey: string): Promise<ApiResult<AdminMarket>>;
  getMarket(code: string): Promise<ApiResult<AdminMarket>>;
  getSettings(code: string): Promise<ApiResult<MarketSettings>>;
  listVersions(code: string, section: string): Promise<ApiResult<Schema<"AdminMarketSettingsVersionList">>>;
  getVersion(code: string, section: string, versionId: string): Promise<ApiResult<SettingsVersion>>;
  createDraft(code: string, section: string, input: Schema<"AdminMarketSettingsDraftInput">, idempotencyKey: string): Promise<ApiResult<SettingsVersion>>;
  updateDraft(code: string, section: string, versionId: string, input: Schema<"AdminMarketSettingsDraftUpdate">): Promise<ApiResult<SettingsVersion>>;
  publishVersion(code: string, section: string, versionId: string, input: Schema<"AdminMarketSettingsPublication">, idempotencyKey: string): Promise<ApiResult<SettingsVersion>>;
  submitVersion(code: string, section: string, versionId: string, input: Schema<"AdminMarketSettingsSubmission">, idempotencyKey: string): Promise<ApiResult<SettingsVersion>>;
  decideVersion(code: string, section: string, versionId: string, input: Schema<"AdminMarketSettingsDecision">, idempotencyKey: string): Promise<ApiResult<SettingsVersion>>;
  discardDraft(code: string, section: string, versionId: string, input: Schema<"AdminMarketSettingsDiscard">, idempotencyKey: string): Promise<ApiResult<SettingsVersion>>;
  cancelVersion(code: string, section: string, versionId: string, input: Schema<"AdminMarketSettingsCancellation">, idempotencyKey: string): Promise<ApiResult<SettingsVersion>>;
  listCities(code: string): Promise<ApiResult<Schema<"AdminCityList">>>;
  createCity(code: string, input: Schema<"AdminCityInput">, idempotencyKey: string): Promise<ApiResult<City>>;
  updateCity(code: string, cityId: string, input: Schema<"AdminCityUpdate">): Promise<ApiResult<City>>;
  listSubCities(code: string, cityId: string): Promise<ApiResult<Schema<"AdminSubCityList">>>;
  createSubCity(code: string, cityId: string, input: Schema<"AdminSubCityInput">, idempotencyKey: string): Promise<ApiResult<SubCity>>;
  updateSubCity(code: string, cityId: string, subCityId: string, input: Schema<"AdminSubCityUpdate">): Promise<ApiResult<SubCity>>;
  listZones(code: string, cityId?: string): Promise<ApiResult<Schema<"AdminCoverageZoneList">>>;
  createZone(code: string, input: Schema<"AdminCoverageZoneInput">, idempotencyKey: string): Promise<ApiResult<CoverageZone>>;
  updateZone(code: string, zoneId: string, input: Schema<"AdminCoverageZoneUpdate">): Promise<ApiResult<CoverageZone>>;
  listAdapters(code: string): Promise<ApiResult<Schema<"AdminIntegrationAdapterList">>>;
  getTranslationStatus(code: string): Promise<ApiResult<TranslationStatus>>;
  getPack(code: string): Promise<ApiResult<MarketPack>>;
  recordEvidence(code: string, item: string, input: Schema<"AdminMarketPackEvidenceInput">): Promise<ApiResult<MarketPackItem>>;
  withdrawEvidence(code: string, item: string, input: Schema<"AdminMarketPackEvidenceWithdrawal">, idempotencyKey: string): Promise<ApiResult<MarketPackItem>>;
  /** One page; pass the last page's `nextCursor` as `cursor` for the next one. */
  listGoLiveRequests(query?: { status?: GoLiveStatus; market?: string; cursor?: string }): Promise<ApiResult<GoLiveRequestList>>;
  createGoLiveRequest(code: string, input: Schema<"AdminGoLiveRequestInput">, idempotencyKey: string): Promise<ApiResult<GoLiveRequest>>;
  getGoLiveRequest(code: string, requestId: string): Promise<ApiResult<GoLiveRequest>>;
  withdrawGoLiveRequest(code: string, requestId: string, input: Schema<"AdminGoLiveRequestWithdrawal">, idempotencyKey: string): Promise<ApiResult<GoLiveRequest>>;
  decideGoLiveRequest(code: string, requestId: string, input: Schema<"AdminGoLiveDecision">, idempotencyKey: string): Promise<ApiResult<GoLiveRequest>>;
}

/**
 * The feature's typed client. Mutations that the contract gives an Idempotency-Key carry the key the
 * caller passes (the user action's key, the same on a retry), and every change to an existing record
 * carries the lockVersion the editor read (the inputs' types require it).
 */
export function createMarketSetupApi({ baseUrl, fetch: fetchImpl = fetch }: MarketSetupApiOptions): MarketSetupApi {
  const root = baseUrl.replace(/\/+$/, "");

  async function call<T>(method: Method, path: string, options: RequestOptions = {}): Promise<ApiResult<T>> {
    const headers: Record<string, string> = { Accept: "application/json, application/problem+json" };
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

  const market = (code: string) => `/api/v1/admin/markets/${segment(code, MARKET_CODE, "market code")}`;
  const versions = (code: string, section: string) => `${market(code)}/settings/${segment(section, SECTION_CODE, "settings section")}/versions`;
  const version = (code: string, section: string, id: string) => `${versions(code, section)}/${segment(id, UUID, "version ID")}`;
  const city = (code: string, id: string) => `${market(code)}/cities/${segment(id, UUID, "city ID")}`;
  const item = (code: string, itemCode: string) => `${market(code)}/pack/items/${segment(itemCode, ITEM_CODE, "Market Pack item")}/evidence`;
  const request = (code: string, id: string) => `${market(code)}/go-live-requests/${segment(id, UUID, "request ID")}`;
  const query = (values: Record<string, string | undefined>) => {
    const search = new URLSearchParams(Object.entries(values).flatMap(([name, value]) => (value === undefined ? [] : [[name, value]])));
    const text = search.toString();
    return text.length === 0 ? "" : `?${text}`;
  };

  return {
    listCurrencies: () => call("GET", "/api/v1/admin/reference/currencies"),
    listLanguages: () => call("GET", "/api/v1/admin/reference/languages"),
    listMarkets: (status) => call("GET", `/api/v1/admin/markets${query({ status })}`),
    createMarket: (body, idempotencyKey) => call("POST", "/api/v1/admin/markets", { body, idempotencyKey }),
    getMarket: (code) => call("GET", market(code)),
    getSettings: (code) => call("GET", `${market(code)}/settings`),
    listVersions: (code, section) => call("GET", versions(code, section)),
    getVersion: (code, section, id) => call("GET", version(code, section, id)),
    createDraft: (code, section, body, idempotencyKey) => call("POST", versions(code, section), { body, idempotencyKey }),
    updateDraft: (code, section, id, body) => call("PUT", version(code, section, id), { body }),
    publishVersion: (code, section, id, body, idempotencyKey) => call("POST", `${version(code, section, id)}/publication`, { body, idempotencyKey }),
    submitVersion: (code, section, id, body, idempotencyKey) => call("POST", `${version(code, section, id)}/submission`, { body, idempotencyKey }),
    decideVersion: (code, section, id, body, idempotencyKey) => call("POST", `${version(code, section, id)}/decision`, { body, idempotencyKey }),
    discardDraft: (code, section, id, body, idempotencyKey) => call("POST", `${version(code, section, id)}/discard`, { body, idempotencyKey }),
    cancelVersion: (code, section, id, body, idempotencyKey) => call("POST", `${version(code, section, id)}/cancellation`, { body, idempotencyKey }),
    listCities: (code) => call("GET", `${market(code)}/cities`),
    createCity: (code, body, idempotencyKey) => call("POST", `${market(code)}/cities`, { body, idempotencyKey }),
    updateCity: (code, id, body) => call("PUT", city(code, id), { body }),
    listSubCities: (code, cityId) => call("GET", `${city(code, cityId)}/sub-cities`),
    createSubCity: (code, cityId, body, idempotencyKey) => call("POST", `${city(code, cityId)}/sub-cities`, { body, idempotencyKey }),
    updateSubCity: (code, cityId, id, body) => call("PUT", `${city(code, cityId)}/sub-cities/${segment(id, UUID, "sub-city ID")}`, { body }),
    listZones: (code, cityId) => call("GET", `${market(code)}/coverage-zones${query({ cityId: cityId === undefined ? undefined : segment(cityId, UUID, "city ID") })}`),
    createZone: (code, body, idempotencyKey) => call("POST", `${market(code)}/coverage-zones`, { body, idempotencyKey }),
    updateZone: (code, id, body) => call("PUT", `${market(code)}/coverage-zones/${segment(id, UUID, "zone ID")}`, { body }),
    listAdapters: (code) => call("GET", `${market(code)}/integration-adapters`),
    getTranslationStatus: (code) => call("GET", `${market(code)}/translations`),
    getPack: (code) => call("GET", `${market(code)}/pack`),
    // The evidence record has no Idempotency-Key in the contract: its lockVersion makes a repeat a 409.
    recordEvidence: (code, itemCode, body) => call("PUT", item(code, itemCode), { body }),
    withdrawEvidence: (code, itemCode, body, idempotencyKey) => call("POST", `${item(code, itemCode)}/withdrawal`, { body, idempotencyKey }),
    listGoLiveRequests: (values = {}) =>
      call("GET", `/api/v1/admin/go-live-requests${query({ status: values.status, market: values.market === undefined ? undefined : segment(values.market, MARKET_CODE, "market code"), cursor: values.cursor })}`),
    createGoLiveRequest: (code, body, idempotencyKey) => call("POST", `${market(code)}/go-live-requests`, { body, idempotencyKey }),
    getGoLiveRequest: (code, id) => call("GET", request(code, id)),
    withdrawGoLiveRequest: (code, id, body, idempotencyKey) => call("POST", `${request(code, id)}/withdrawal`, { body, idempotencyKey }),
    decideGoLiveRequest: (code, id, body, idempotencyKey) => call("POST", `${request(code, id)}/decision`, { body, idempotencyKey }),
  };
}
