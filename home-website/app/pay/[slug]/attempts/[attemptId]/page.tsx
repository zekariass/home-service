import { createTranslator, isLocale } from "@home-service/i18n/website";

import { LinkProblemView, LinkShell, type LinkProblem } from "@/features/payment-link/LinkViews";
import { linkAttemptPath, linkCheckoutPath } from "@/features/payment-link/paths";
import { isTokenFingerprint, paymentLinkToken, tokenFingerprint } from "@/features/payment-link/token";
import { AttemptUncheckedView, AttemptView } from "@/features/payments/AttemptView";
import { methodNameOf } from "@/features/payments/model";
import { requestTime } from "@/features/requests/display";
import { paymentMethodsOf, type PaymentMethod } from "@/lib/api/billing";
import { apiBaseUrl } from "@/lib/api/config";
import { isUuid } from "@/lib/api/ids";
import { getPaymentLinkAttempt } from "@/lib/api/payment-links";
import { DEFAULT_DISPLAY, instantDateText, instantTimeText } from "@/lib/format/when";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";
import { activeMarkets } from "@/lib/market/server";

/**
 * The methods of every active market (cached reference data), for the attempt's method name, and
 * the time zone for its time. OPEN-QUESTION (listed in the P1.D3 pull request): the attempt does
 * not name its market, so with more than one active market the time is shown in UTC. Should
 * PaymentAttemptProgress carry `marketCode`?
 */
async function knownMethods(): Promise<{ readonly methods: PaymentMethod[]; readonly timeZone: string }> {
  const markets = (await activeMarkets()) ?? [];
  const lists = await Promise.all(markets.map((market) => paymentMethodsOf(market.code)));
  return { methods: lists.flatMap((list) => list ?? []), timeZone: markets.length === 1 ? markets[0]!.timeZone : "UTC" };
}

/*
 * The waiting and result screen of an attempt started through the link, `/pay/<locale>/attempts/
 * <attemptId>` (getPaymentLinkAttempt, a POST with the token in its body). It polls while the
 * attempt is not final (AttemptView). An attempt can still be read for a while after the link
 * expires or is revoked (billing.yaml), so a payment under way never looks failed.
 */
export default async function PaymentLinkAttemptPage({ params, searchParams }: PageProps<"/pay/[slug]/attempts/[attemptId]">) {
  const [{ slug, attemptId }, query] = await Promise.all([params, searchParams]);
  const locale = isLocale(slug) ? slug : DEFAULT_LOCALE;
  const checkout = linkCheckoutPath(locale);
  const pageLink = isTokenFingerprint(query.link) ? query.link : null;
  const auto = query.auto !== "off";
  const at = (options: { auto?: boolean } = {}) => linkAttemptPath(locale, attemptId, { link: pageLink, ...options });
  const path = isUuid(attemptId) ? at() : checkout;
  const problem = (kind: LinkProblem, extra: { retryAfterSeconds?: number | null; reference?: string | null } = {}) => (
    <LinkShell locale={locale} path={path}>
      <LinkProblemView locale={locale} problem={kind} retryHref={kind === "attemptNotFound" || kind === "otherLink" ? checkout : path} {...extra} />
    </LinkShell>
  );
  if (!isLocale(slug) || !isUuid(attemptId)) return problem("invalid");
  const token = await paymentLinkToken();
  if (token === null) return problem("missing");
  // This page was opened for another link than the one this browser now keeps (a second link
  // opened since): never show or follow that link's payment with this link's token.
  if (pageLink !== null && pageLink !== tokenFingerprint(token)) return problem("otherLink");
  const baseUrl = apiBaseUrl();
  if (baseUrl === null) return problem("error");
  const [result, known] = await Promise.all([getPaymentLinkAttempt({ baseUrl }, token, attemptId), knownMethods()]);
  const links = { self: at({ auto }), autoOff: at({ auto: false }), autoOn: at() };
  if (!result.ok) {
    const { status, retryAfterSeconds, correlationId } = result.problem;
    if (status === 410) return problem("expired");
    if (status === 404) return problem("attemptNotFound");
    // A read that failed for a moment does not change the payment: keep waiting and read again.
    if (status === null || status === 429 || status >= 500) {
      return (
        <LinkShell locale={locale} path={path}>
          <AttemptUncheckedView locale={locale} auto={auto} links={links} retryAfterSeconds={retryAfterSeconds} reference={correlationId} />
        </LinkShell>
      );
    }
    // A 400 is a malformed body (the token's form is checked before the call): an error to quote.
    return problem("error", { reference: correlationId });
  }
  const payments = createTranslator(locale, "websitePayments");
  const { attempt } = result.data;
  const now = await requestTime();
  const when = attempt.confirmedAt === undefined ? null : `${instantDateText(locale, attempt.confirmedAt, known.timeZone, DEFAULT_DISPLAY)} · ${instantTimeText(locale, attempt.confirmedAt, known.timeZone, DEFAULT_DISPLAY)}`;
  const paid = result.data.checkoutState === "PAID";
  return (
    <LinkShell locale={locale} path={path}>
      <AttemptView
        locale={locale}
        progress={result.data}
        methodName={methodNameOf(locale, attempt.method, known.methods)}
        now={now}
        auto={auto}
        when={when}
        links={{
          ...links,
          resend: paid ? null : linkCheckoutPath(locale, { method: attempt.method }),
          checkout: paid ? null : checkout,
          done: { href: checkout, label: payments("attempt.seeInvoice") },
        }}
      />
    </LinkShell>
  );
}
