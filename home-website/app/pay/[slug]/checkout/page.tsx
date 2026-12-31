import { isLocale } from "@home-service/i18n/website";
import { io } from "next/cache";

import { LinkCheckoutView, LinkProblemView, LinkShell, type LinkProblem } from "@/features/payment-link/LinkViews";
import { linkCheckoutPath } from "@/features/payment-link/paths";
import { paymentLinkToken, tokenFingerprint } from "@/features/payment-link/token";
import { reloadNoticeOf } from "@/features/payments/model";
import { apiBaseUrl } from "@/lib/api/config";
import { getPaymentLinkCheckout } from "@/lib/api/payment-links";
import { DEFAULT_DISPLAY, instantDateText, instantTimeText } from "@/lib/format/when";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { activeMarkets } from "@/lib/market/server";

/*
 * The payment-link checkout, `/pay/<locale>/checkout` (P1.D3). The token is read from the link's
 * cookie on the server and sent in a POST body (getPaymentLinkCheckout); the page itself has no
 * token in its address. Rendered in full before it is sent (app/pay/[slug]/layout.tsx).
 */
export default async function PaymentLinkCheckoutPage({ params, searchParams }: PageProps<"/pay/[slug]/checkout">) {
  const [{ slug }, query] = await Promise.all([params, searchParams]);
  const locale = isLocale(slug) ? slug : DEFAULT_LOCALE;
  const path = linkCheckoutPath(locale);
  const problem = (kind: LinkProblem, extra: { retryAfterSeconds?: number | null; reference?: string | null } = {}) => (
    <LinkShell locale={locale} path={path}>
      <LinkProblemView locale={locale} problem={kind} retryHref={path} {...extra} />
    </LinkShell>
  );
  if (!isLocale(slug) || query.link === "invalid") return problem("invalid");
  if (query.link === "expiredPending") return problem("expiredPending");
  const token = await paymentLinkToken();
  if (token === null) return problem("missing");
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return problem("error");
  const result = await getPaymentLinkCheckout({ baseUrl }, token);
  if (!result.ok) {
    const { status, retryAfterSeconds, correlationId } = result.problem;
    if (status === 410) return problem("expired");
    if (status === 404) return problem("invalid");
    if (status === 429) return problem("tooManyRequests", { retryAfterSeconds });
    // A 400 is a malformed body (the token's form is checked before the call): an error to quote.
    return problem("error", { reference: correlationId });
  }
  const markets = await activeMarkets();
  const timeZone = markets?.find((market) => market.code === result.data.checkout.marketCode)?.timeZone ?? "UTC";
  const expiresAt = result.data.link.expiresAt;
  const validUntil = `${instantDateText(locale, expiresAt, timeZone, DEFAULT_DISPLAY)} · ${instantTimeText(locale, expiresAt, timeZone, DEFAULT_DISPLAY)}`;
  await io();
  return (
    <LinkShell locale={locale} path={path}>
      <LinkCheckoutView
        locale={locale}
        data={result.data}
        notice={reloadNoticeOf(query.notice)}
        method={typeof query.method === "string" ? query.method : null}
        // One key per page shown: pressing twice, or sending again after a lost answer, starts one attempt.
        initialKey={crypto.randomUUID()}
        fingerprint={tokenFingerprint(token)}
        linkChanged={query.link === "changed"}
        validUntil={validUntil}
      />
    </LinkShell>
  );
}
