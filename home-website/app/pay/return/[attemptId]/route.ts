import { type NextRequest } from "next/server";

import { linkAttemptPath, linkCheckoutPath } from "@/features/payment-link/paths";
import { PAYMENT_LINK_COOKIE, tokenFingerprint } from "@/features/payment-link/token";
import { apiBaseUrl } from "@/lib/api/config";
import { isUuid } from "@/lib/api/ids";
import { isPaymentLinkToken, recordPaymentLinkAttemptReturn } from "@/lib/api/payment-links";
import { LOCALE_COOKIE, preferredLocale } from "@/lib/i18n/locale";

/*
 * The gateway's return page for an attempt started through a payment link (billing.yaml
 * recordPaymentLinkAttemptReturn): `<website>/pay/return/<attemptId>`, which names the attempt only,
 * never the token, so the gateway never sees it. The token comes from the link's cookie (SameSite=Lax:
 * sent on the gateway's top-level redirect back). It asks the API for a verify call (no status
 * change, idempotent) and answers 303 to the waiting screen, dropping whatever the gateway added to
 * the address. The gateway's return URL is set with the real adapters (P1.D2, Follow-ups).
 */

function seeOther(location: string): Response {
  return new Response(null, { status: 303, headers: { Location: location, "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" } });
}

export async function GET(request: NextRequest, { params }: RouteContext<"/pay/return/[attemptId]">): Promise<Response> {
  const { attemptId } = await params;
  const locale = preferredLocale(request.cookies.get(LOCALE_COOKIE)?.value, request.headers.get("accept-language"));
  if (!isUuid(attemptId)) return seeOther(linkCheckoutPath(locale, { link: "invalid" }));
  const token = request.cookies.get(PAYMENT_LINK_COOKIE)?.value;
  const baseUrl = apiBaseUrl();
  // Whatever the answer, the waiting screen reads the attempt as it is now.
  if (isPaymentLinkToken(token) && baseUrl !== null) await recordPaymentLinkAttemptReturn({ baseUrl }, token, attemptId);
  return seeOther(linkAttemptPath(locale, attemptId, { link: isPaymentLinkToken(token) ? tokenFingerprint(token) : null }));
}
