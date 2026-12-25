import "server-only";

import { cookies } from "next/headers";

import { isPaymentLinkToken } from "@/lib/api/payment-links";
import { isDevelopmentBuild } from "@/lib/runtime/environment";

/*
 * How the payment-link checkout keeps the link's token (billing.yaml "PAYMENT-LINK TOKEN", guidance
 * for P1.D3). The link is `<website>/pay/<token>`. Opening it (app/pay/[slug]/route.ts) only moves
 * the token into this cookie and answers 303 to `/pay/<locale>/checkout`, so the token leaves the
 * address bar, the history and later Referer headers at once, and no page URL of the website, no
 * analytics and no gateway ever sees it. The pages read it from the cookie on the server and send it
 * to the API in a POST body only.
 *
 * The cookie: HttpOnly (no script reads it), Secure (not in `next dev`, which serves plain http),
 * SameSite=Lax (sent when the gateway's page sends the customer back, a top-level GET), Path=/pay
 * (sent to the checkout pages only, never to the rest of the website), and no Max-Age: it ends with
 * the browser session, and the API checks the link's own expiry on every call. `__Secure-` makes
 * a browser refuse it over plain http. One link at a time: opening another link replaces it.
 */

const developmentBuild = isDevelopmentBuild();

export const PAYMENT_LINK_COOKIE = developmentBuild ? "hs-pay-link" : "__Secure-hs-pay-link";
export const PAYMENT_LINK_PATH = "/pay";

export const paymentLinkCookieOptions = {
  httpOnly: true,
  secure: !developmentBuild,
  sameSite: "lax",
  path: PAYMENT_LINK_PATH,
} as const;

/** The token of the link this browser opened, or null. Never logged. */
export async function paymentLinkToken(): Promise<string | null> {
  const value = (await cookies()).get(PAYMENT_LINK_COOKIE)?.value;
  return isPaymentLinkToken(value) ? value : null;
}
