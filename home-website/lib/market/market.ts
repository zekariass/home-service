import { isDevelopmentBuild, runtimeVariable } from "@/lib/runtime/environment";

/*
 * The market the website acts in (Design §13.1). A signed-in customer always acts in the market
 * of their account (identity). A visitor acts in the market of the hs-market cookie, chosen with the
 * market switcher among the active markets, else in HOME_WEBSITE_DEFAULT_MARKET. Only `next dev`
 * falls back to Ethiopia (ET) when that is not set; a production build without it shows a
 * configuration error where a market is needed rather than guess one.
 */

export const MARKET_COOKIE = "hs-market";
const DEVELOPMENT_DEFAULT_MARKET = "ET";
const MARKET_CODE = /^[A-Z]{2}$/;

export function isMarketCode(value: unknown): value is string {
  return typeof value === "string" && MARKET_CODE.test(value);
}

export function defaultMarket(
  env: Readonly<Record<string, string | undefined>> = process.env,
  developmentBuild: boolean = isDevelopmentBuild(),
): string | null {
  const configured = runtimeVariable("HOME_WEBSITE_DEFAULT_MARKET", env)?.trim();
  if (isMarketCode(configured)) return configured;
  return developmentBuild ? DEVELOPMENT_DEFAULT_MARKET : null;
}

/**
 * The international calling code and trunk prefix of a market's phone numbers (ITU-T E.164
 * assignments, not business rules). The markets contract does not publish phone formats yet
 * (identity.yaml PhoneNumber: "Validation against each market's phone formats comes with market
 * configuration"), so the website keeps the launch and first-expansion markets here, and the API
 * validates every number against the market's numbering plan (400 otherwise).
 * Follow-up: read them from the markets API once it publishes them.
 */
const PHONE_PLANS: Readonly<Record<string, { readonly callingCode: string; readonly trunkPrefix: string }>> = {
  ET: { callingCode: "251", trunkPrefix: "0" },
  UG: { callingCode: "256", trunkPrefix: "0" },
};

export function callingCodeOf(market: string): string | null {
  return PHONE_PLANS[market]?.callingCode ?? null;
}

/**
 * The E.164 form of what the customer typed, or null. A number starting with "+" (or "00") is taken
 * as international, for customers abroad; any other is a national number of the market, with its
 * trunk prefix dropped. Spaces, dots, hyphens and brackets are ignored.
 */
export function toE164(input: string, market: string): string | null {
  const compact = input.replace(/[\s().-]/g, "");
  let international: string;
  if (compact.startsWith("+")) international = compact.slice(1);
  else if (compact.startsWith("00")) international = compact.slice(2);
  else {
    const plan = PHONE_PLANS[market];
    if (plan === undefined) return null;
    const national = compact.startsWith(plan.trunkPrefix) ? compact.slice(plan.trunkPrefix.length) : compact;
    international = `${plan.callingCode}${national}`;
  }
  return /^[1-9][0-9]{7,14}$/.test(international) ? `+${international}` : null;
}

/** "+251 900 000 012": the number as the customer reads it, grouped after the calling code. */
export function formatPhoneNumber(e164: string, market: string): string {
  const code = callingCodeOf(market);
  const digits = e164.slice(1);
  if (code !== null && digits.startsWith(code)) {
    const rest = digits.slice(code.length);
    return `+${code} ${rest.replace(/(\d{3})(?=\d)/g, "$1 ")}`.trim();
  }
  return e164;
}
