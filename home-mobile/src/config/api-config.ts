// Where the app finds the API. Values come from EXPO_PUBLIC_ environment variables, which Expo
// builds into the app (https://docs.expo.dev/guides/environment-variables/), so they must never
// hold a secret. See .env.example.

/** The API settings the app was built with. */
export interface ApiConfig {
  /** Origin of the API, without a trailing slash, for example `https://api.example.test`. */
  readonly baseUrl: string;
  /**
   * Market code sent as the provisional `X-Market` header (contracts/openapi/modules/shared.yaml).
   * P0.12 replaces the header with the signed-in user's market; customer sign-in (P1.M1) then
   * takes the market from the session instead. It also names the market whose catalogue and
   * cities the app shows (`GET /api/v1/markets/{code}/...`).
   */
  readonly market: string | undefined;
}

export type ApiConfigResult =
  | { readonly ok: true; readonly config: ApiConfig }
  | { readonly ok: false; readonly reason: 'missing-base-url' | 'invalid-base-url' | 'insecure-base-url' | 'invalid-market' };

const MARKET_CODE = /^[A-Z]{2}$/;

/**
 * Validates the build's API settings. A release build only talks to an `https` API; plain
 * `http` is accepted in development, where the emulator reaches the host at 10.0.2.2.
 */
export function readApiConfig(
  values: { readonly baseUrl: string | undefined; readonly market: string | undefined },
  isDevelopment: boolean,
): ApiConfigResult {
  const raw = values.baseUrl?.trim();
  if (raw === undefined || raw === '') {
    return { ok: false, reason: 'missing-base-url' };
  }
  // No user:password@ in the authority: EXPO_PUBLIC_ values are readable by anyone with the app.
  const match = /^(https?):\/\/[^/\s?#@]+(\/[^\s?#@]*)?$/.exec(raw);
  if (match === null) {
    return { ok: false, reason: 'invalid-base-url' };
  }
  if (match[1] === 'http' && !isDevelopment) {
    return { ok: false, reason: 'insecure-base-url' };
  }
  const market = values.market?.trim() === '' ? undefined : values.market?.trim();
  if (market !== undefined && !MARKET_CODE.test(market)) {
    return { ok: false, reason: 'invalid-market' };
  }
  return { ok: true, config: { baseUrl: raw.replace(/\/+$/, ''), market } };
}

/**
 * The settings this build was made with. `process.env.EXPO_PUBLIC_*` must be read with dot
 * notation: Expo replaces exactly those expressions at build time.
 */
export function buildApiConfig(): ApiConfigResult {
  return readApiConfig(
    { baseUrl: process.env.EXPO_PUBLIC_API_BASE_URL, market: process.env.EXPO_PUBLIC_MARKET },
    __DEV__,
  );
}
