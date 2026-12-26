import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { receiptPath } from "@/features/payments/paths";
import { ReceiptView } from "@/features/payments/ReceiptsView";
import { displayContext } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyReceipt, paymentMethodsOf } from "@/lib/api/billing";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websitePayments")("receipt.pageTitle"), robots: { index: false } };
}

export default async function ReceiptPage({ params }: PageProps<"/[locale]/account/receipts/[receiptId]">) {
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Receipt locale={locale} params={params} />
    </Suspense>
  );
}

async function Receipt({ locale, params }: { locale: Locale; params: PageProps<"/[locale]/account/receipts/[receiptId]">["params"] }) {
  const { receiptId } = await params;
  if (!isUuid(receiptId)) notFound();
  const path = receiptPath(locale, receiptId);
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [receipt, context, methods] = await Promise.all([getMyReceipt(access.caller, receiptId), displayContext(access.caller), paymentMethodsOf(access.session.market)]);
  if (!receipt.ok) {
    if (receipt.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={receipt.problem} returnTo={path} />;
  }
  return <ReceiptView locale={locale} receipt={receipt.data} methods={methods ?? []} dates={context} />;
}
