import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { Breadcrumbs } from "@/components/ui/details";
import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { AttemptUncheckedView, AttemptView } from "@/features/payments/AttemptView";
import { methodNameOf } from "@/features/payments/model";
import { attemptPath, checkoutPath, invoicePath, invoicesPath, receiptsPath } from "@/features/payments/paths";
import { displayContext, requestTime } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyPaymentAttempt, paymentMethodsOf } from "@/lib/api/billing";
import { isUuid } from "@/lib/api/ids";
import { instantDateText, instantTimeText } from "@/lib/format/when";
import { pageLocale } from "@/lib/i18n/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websitePayments")("attempt.pageTitle"), robots: { index: false } };
}

export default async function PaymentAttemptPage({ params, searchParams }: PageProps<"/[locale]/account/invoices/[invoiceId]/payments/[attemptId]">) {
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <PaymentAttempt locale={locale} params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function PaymentAttempt({
  locale,
  params,
  searchParams,
}: {
  locale: Locale;
  params: PageProps<"/[locale]/account/invoices/[invoiceId]/payments/[attemptId]">["params"];
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const [{ invoiceId, attemptId }, query] = await Promise.all([params, searchParams]);
  if (!isUuid(invoiceId) || !isUuid(attemptId)) notFound();
  const path = attemptPath(locale, invoiceId, attemptId);
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [progress, context, methods] = await Promise.all([getMyPaymentAttempt(access.caller, attemptId), displayContext(access.caller), paymentMethodsOf(access.session.market)]);
  const auto = query.auto !== "off";
  if (!progress.ok) {
    const { status, retryAfterSeconds, correlationId } = progress.problem;
    if (status === 404) notFound();
    // A read that failed for a moment does not change the payment: keep waiting and read again.
    if (status === null || status === 429 || status >= 500) {
      return <AttemptUncheckedView locale={locale} auto={auto} links={{ self: auto ? path : `${path}?auto=off`, autoOff: `${path}?auto=off`, autoOn: path }} retryAfterSeconds={retryAfterSeconds} reference={correlationId} />;
    }
    return <AccountProblem locale={locale} problem={progress.problem} returnTo={path} />;
  }
  const t = createTranslator(locale, "websitePayments");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const { attempt } = progress.data;
  const now = await requestTime();
  const confirmedAt = attempt.confirmedAt;
  const when = confirmedAt === undefined ? null : `${instantDateText(locale, confirmedAt, context.timeZone, context.display)} · ${instantTimeText(locale, confirmedAt, context.timeZone, context.display)}`;
  const paid = progress.data.checkoutState === "PAID";
  return (
    <>
      <Breadcrumbs
        label={requests("breadcrumbs")}
        crumbs={[
          { label: account("overview.title"), href: `/${locale}/account` },
          { label: t("invoices.title"), href: invoicesPath(locale) },
          { label: t("attempt.invoiceCrumb"), href: invoicePath(locale, invoiceId) },
          { label: t("attempt.crumb") },
        ]}
      />
      <AttemptView
        locale={locale}
        progress={progress.data}
        methodName={methodNameOf(locale, attempt.method, methods ?? [])}
        now={now}
        auto={auto}
        when={when}
        links={{
          self: auto ? path : `${path}?auto=off`,
          autoOff: `${path}?auto=off`,
          autoOn: path,
          resend: paid ? null : checkoutPath(locale, invoiceId, attempt.method),
          checkout: paid ? null : checkoutPath(locale, invoiceId),
          done: paid ? { href: receiptsPath(locale), label: t("attempt.seeReceipts") } : { href: invoicePath(locale, invoiceId), label: t("attempt.seeInvoice") },
        }}
      />
    </>
  );
}
