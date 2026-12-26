import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { InvoiceView } from "@/features/payments/InvoicesView";
import { invoicePath } from "@/features/payments/paths";
import { displayContext } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyInvoice, paymentMethodsOf } from "@/lib/api/billing";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websitePayments")("invoice.pageTitle"), robots: { index: false } };
}

export default async function InvoicePage({ params }: PageProps<"/[locale]/account/invoices/[invoiceId]">) {
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Invoice locale={locale} params={params} />
    </Suspense>
  );
}

async function Invoice({ locale, params }: { locale: Locale; params: PageProps<"/[locale]/account/invoices/[invoiceId]">["params"] }) {
  const { invoiceId } = await params;
  if (!isUuid(invoiceId)) notFound();
  const path = invoicePath(locale, invoiceId);
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [invoice, context, methods] = await Promise.all([getMyInvoice(access.caller, invoiceId), displayContext(access.caller), paymentMethodsOf(access.session.market)]);
  if (!invoice.ok) {
    if (invoice.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={invoice.problem} returnTo={path} />;
  }
  return <InvoiceView locale={locale} invoice={invoice.data} methods={methods} dates={context} />;
}
