import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { receiptsPath } from "@/features/payments/paths";
import { ReceiptListView } from "@/features/payments/ReceiptsView";
import { displayContext } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { listMyReceipts, paymentMethodsOf } from "@/lib/api/billing";
import { cursorOf } from "@/lib/api/ids";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/receipts">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websitePayments")("receipts.title"), robots: { index: false } };
}

export default async function ReceiptsPage({ params, searchParams }: PageProps<"/[locale]/account/receipts">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Receipts locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function Receipts({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const path = receiptsPath(locale);
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [receipts, context, methods] = await Promise.all([listMyReceipts(access.caller, cursorOf(query.cursor)), displayContext(access.caller), paymentMethodsOf(access.session.market)]);
  if (!receipts.ok) return <AccountProblem locale={locale} problem={receipts.problem} returnTo={path} />;
  return <ReceiptListView locale={locale} receipts={receipts.data.items} nextCursor={receipts.data.nextCursor ?? null} methods={methods ?? []} dates={context} />;
}
