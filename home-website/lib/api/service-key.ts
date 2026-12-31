import { isIP } from "node:net";

import { runtimeVariable } from "@/lib/runtime/environment";

/*
 * No `import "server-only"`: instrumentation.ts reads websiteServerConfigurationProblem at start-up. Nothing here
 * is sent anywhere; lib/api/website-server.ts sends the headers.
 *
 * The website server's own credential for the operations it calls for a visitor (shared.yaml
 * `websiteServer` and `ClientIp`): billing's payment links and checkout (billing.yaml, file header
 * "PAYMENT-LINK TOKEN") and identity's sign-in, resend and step-up codes (identity.yaml, file header
 * "PER-CLIENT LIMITS"). The API rate-limits these per client address; the website's server calls
 * it for every visitor, so it forwards each visitor's address in X-Client-IP, which the API trusts
 * only together with a valid X-Service-Key.
 *
 * - HOME_WEBSITE_SERVICE_KEY: the key, a secret per environment from the secret store. Read on the
 *   server when a call is made, never at build time, never logged, never sent to a browser (only
 *   the server-only lib/api/website-server.ts sends it; the website has no NEXT_PUBLIC_
 *   variables). Required in a production build: the server refuses to start without it
 *   (instrumentation.ts), because the API would count every customer as the website's one address.
 * - HOME_WEBSITE_CLIENT_IP_HEADER: the request header in which the deployment's own reverse proxy
 *   or load balancer puts the visitor's address, for example `x-real-ip`. For a list header such as
 *   `x-forwarded-for`, the LAST entry is taken: the one the website's own proxy appended, which a
 *   visitor cannot choose (entries before it can be forged). Required in a production build, like
 *   the key. The proxy must OVERWRITE that header on every request: Next.js sets x-forwarded-for
 *   only when it is absent, so a header a visitor sent would otherwise reach the website as it is
 *   (home-website/README.md, "Deployment").
 *   Which header to trust depends on the hosting, which is not decided (OPEN-QUESTION, PR "Open
 *   questions": the hosting's proxy header).
 *
 * The address is checked to be an IPv4 or IPv6 address and otherwise dropped. It is personal data:
 * it goes to the API in this header only, never into a log or a page.
 */

export const SERVICE_KEY_VARIABLE = "HOME_WEBSITE_SERVICE_KEY";
export const CLIENT_IP_HEADER_VARIABLE = "HOME_WEBSITE_CLIENT_IP_HEADER";

const HEADER_NAME = /^[a-z0-9-]{1,64}$/;

/** A usable key: 16 to 256 visible ASCII characters, so it can never break a header. */
const SERVICE_KEY = /^[\x21-\x7e]{16,256}$/;

/** The configured service key, or null when none is configured or it is not a usable key. */
export function serviceKey(env: Readonly<Record<string, string | undefined>> = process.env): string | null {
  const key = runtimeVariable(SERVICE_KEY_VARIABLE, env)?.trim();
  return key !== undefined && SERVICE_KEY.test(key) ? key : null;
}

/**
 * Why a production server must not start (instrumentation.ts), or null. Without the key or the
 * header the API counts every customer as the website's one address, so a few waiting screens
 * polling would bring every customer to 429 (fail closed, like HOME_WEBSITE_ORIGIN). The value of
 * the key is never part of the message.
 */
export function websiteServerConfigurationProblem(env: Readonly<Record<string, string | undefined>> = process.env): string | null {
  if (serviceKey(env) === null) {
    return runtimeVariable(SERVICE_KEY_VARIABLE, env)?.trim()
      ? `${SERVICE_KEY_VARIABLE} is not a usable key (16 to 256 visible ASCII characters)`
      : `${SERVICE_KEY_VARIABLE} is required in a production build (the website server's key for the payment and sign-in calls, from the secret store)`;
  }
  const header = runtimeVariable(CLIENT_IP_HEADER_VARIABLE, env)?.trim().toLowerCase();
  if (!header) return `${CLIENT_IP_HEADER_VARIABLE} is required in a production build (the request header in which the deployment's proxy puts the visitor's address, for example x-real-ip)`;
  if (!HEADER_NAME.test(header)) return `${CLIENT_IP_HEADER_VARIABLE} is not a header name (letters, digits and hyphens)`;
  return null;
}

/** The visitor's address from the configured header, or null when none is configured or usable. */
export function clientIpFrom(requestHeaders: Pick<Headers, "get">, env: Readonly<Record<string, string | undefined>> = process.env): string | null {
  const name = runtimeVariable(CLIENT_IP_HEADER_VARIABLE, env)?.trim().toLowerCase();
  if (!name || !HEADER_NAME.test(name)) return null;
  const value = requestHeaders.get(name);
  if (value === null) return null;
  const last = value.split(",").at(-1)?.trim() ?? "";
  return last.length <= 45 && isIP(last) !== 0 ? last : null;
}
