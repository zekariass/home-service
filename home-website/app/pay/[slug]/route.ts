import { isLocale } from "@home-service/i18n/website";
import { NextResponse, type NextRequest } from "next/server";

import { linkCheckoutPath } from "@/features/payment-link/paths";
import { PAYMENT_LINK_COOKIE, paymentLinkCookieOptions } from "@/features/payment-link/token";
import { isPaymentLinkToken } from "@/lib/api/payment-links";
import { LOCALE_COOKIE, preferredLocale } from "@/lib/i18n/locale";

/*
 * Opening a payment link, `GET /pay/<token>` (billing.yaml "PAYMENT-LINK TOKEN", guidance for
 * P1.D3). It only moves the token into the link's cookie (features/payment-link/token.ts) and
 * answers 303 to `/pay/<locale>/checkout`, which has no token in it: the token leaves the address
 * bar and the history at once, and no later Referer carries it. It calls no API operation and has
 * no other effect, because link-preview bots in SMS, WhatsApp and Telegram fetch it too. The
 * language is the visitor's choice (hs-locale) or their browser's.
 *
 * `/pay/en` and `/pay/am` (no page of their own) go to that language's checkout. Anything that is
 * not a token clears the cookie and shows "this link isn't valid".
 */

function seeOther(location: string): NextResponse {
  return new NextResponse(null, { status: 303, headers: { Location: location, "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" } });
}

export async function GET(request: NextRequest, { params }: RouteContext<"/pay/[slug]">): Promise<Response> {
  const { slug } = await params;
  if (isLocale(slug)) return seeOther(linkCheckoutPath(slug));
  const locale = preferredLocale(request.cookies.get(LOCALE_COOKIE)?.value, request.headers.get("accept-language"));
  if (!isPaymentLinkToken(slug)) {
    const response = seeOther(linkCheckoutPath(locale, { link: "invalid" }));
    response.cookies.set(PAYMENT_LINK_COOKIE, "", { ...paymentLinkCookieOptions, maxAge: 0 });
    return response;
  }
  const response = seeOther(linkCheckoutPath(locale));
  response.cookies.set(PAYMENT_LINK_COOKIE, slug, paymentLinkCookieOptions);
  return response;
}
