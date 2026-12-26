import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { invoiceFilterOf, InvoiceListView } from "@/features/payments/InvoicesView";
import { displayContext } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { INVOICE_STATUSES_TO_PAY, listMyInvoices } from "@/lib/api/billing";
import { cursorOf } from "@/lib/api/ids";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/invoices">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websitePayments")("invoices.title"), robots: { index: false } };
}

export default async function InvoicesPage({ params, searchParams }: PageProps<"/[locale]/account/invoices">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Invoices locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function Invoices({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const path = `/${locale}/account/invoices`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const filter = invoiceFilterOf(query.filter);
  const statuses = filter === "toPay" ? INVOICE_STATUSES_TO_PAY : filter === "paid" ? (["PAID"] as const) : [];
  const [invoices, context] = await Promise.all([listMyInvoices(access.caller, { statuses, cursor: cursorOf(query.cursor) }), displayContext(access.caller)]);
  if (!invoices.ok) return <AccountProblem locale={locale} problem={invoices.problem} returnTo={path} />;
  return <InvoiceListView locale={locale} filter={filter} invoices={invoices.data.items} nextCursor={invoices.data.nextCursor ?? null} dates={context} />;
}
