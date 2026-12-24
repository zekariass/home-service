import type { paths } from "@home-service/api-client";

/** GET /api/v1/markets, 200: the type generated from the contract (contracts/openapi/modules/markets.yaml). */
export type MarketList = paths["/api/v1/markets"]["get"]["responses"][200]["content"]["application/json"];
export type Market = MarketList["items"][number];

export type ApiResult<T> =
  | { readonly ok: true; readonly data: T }
  | {
      readonly ok: false;
      /** The HTTP status, or null when the API could not be reached or answered something unreadable. */
      readonly status: number | null;
      /** The API's X-Correlation-Id, for the error reference shown to the user. */
      readonly correlationId: string | null;
    };

export interface ApiClientOptions {
  readonly baseUrl: string;
  /**
   * The selected market's code, sent as the X-Market header (shared.yaml, provisional until P0.12
   * ties it to the signed-in user). Null sends no header, for platform-wide reference data.
   */
  readonly market: string | null;
  readonly fetch?: typeof fetch;
}

export interface ApiClient {
  listMarkets(): Promise<ApiResult<MarketList>>;
}

const MARKET_CODE = /^[A-Z]{2}$/;

/**
 * A small typed client over the generated contract types, used from server components and server
 * actions only. Request and response types come from @home-service/api-client; a runtime client
 * shared by every app (with authentication) is a later task (packages/api-client README).
 */
export function createApiClient({ baseUrl, market, fetch: fetchImpl = fetch }: ApiClientOptions): ApiClient {
  if (market !== null && !MARKET_CODE.test(market)) {
    throw new Error(`Not a market code: ${market}`);
  }
  const root = baseUrl.replace(/\/+$/, "");

  async function get<T>(path: keyof paths): Promise<ApiResult<T>> {
    const headers: Record<string, string> = { Accept: "application/json" };
    if (market !== null) headers["X-Market"] = market;
    let response: Response;
    try {
      response = await fetchImpl(`${root}${path}`, { headers, cache: "no-store" });
    } catch {
      return { ok: false, status: null, correlationId: null };
    }
    const correlationId = response.headers.get("X-Correlation-Id");
    if (!response.ok) return { ok: false, status: response.status, correlationId };
    try {
      return { ok: true, data: (await response.json()) as T };
    } catch {
      return { ok: false, status: null, correlationId };
    }
  }

  return {
    listMarkets: () => get<MarketList>("/api/v1/markets"),
  };
}
