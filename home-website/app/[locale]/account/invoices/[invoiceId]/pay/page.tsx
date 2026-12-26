import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { io } from "next/cache";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { InvoiceCheckoutView } from "@/features/payments/InvoiceCheckoutView";
import { reloadNoticeOf } from "@/features/payments/model";
import { checkoutPath } from "@/features/payments/paths";
import { checkoutContext } from "@/features/payments/server";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyInvoiceCheckout } from "@/lib/api/billing";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websitePayments")("checkout.pageTitle"), robots: { index: false } };
}

export default async function PayInvoicePage({ params, searchParams }: PageProps<"/[locale]/account/invoices/[invoiceId]/pay">) {
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <PayInvoice locale={locale} params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function PayInvoice({
  locale,
  params,
  searchParams,
}: {
  locale: Locale;
  params: PageProps<"/[locale]/account/invoices/[invoiceId]/pay">["params"];
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  const [{ invoiceId }, query] = await Promise.all([params, searchParams]);
  if (!isUuid(invoiceId)) notFound();
  const path = checkoutPath(locale, invoiceId);
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [checkout, context] = await Promise.all([getMyInvoiceCheckout(access.caller, invoiceId), checkoutContext(access.caller)]);
  if (!checkout.ok) {
    if (checkout.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={checkout.problem} returnTo={path} />;
  }
  await io();
  return (
    <InvoiceCheckoutView
      locale={locale}
      invoiceId={invoiceId}
      checkout={checkout.data}
      notice={reloadNoticeOf(query.notice)}
      method={typeof query.method === "string" ? query.method : null}
      phone={context.phone}
      // One key per page shown: pressing twice, or sending again after a lost answer, starts one attempt.
      initialKey={crypto.randomUUID()}
      dates={context.dates}
    />
  );
}
