import { createTranslator, type Locale } from "@home-service/i18n/website";
import type { Metadata } from "next";
import { io } from "next/cache";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { RateVisitForm } from "@/features/orders/VisitForms";
import { aspectName, RateVisitView } from "@/features/orders/VisitView";
import { displayContext } from "@/features/requests/display";
import { NotFoundView } from "@/features/shell/NotFoundView";
import { NotConfiguredState } from "@/features/shell/States";
import { getMyVisit } from "@/lib/api/fulfilment";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websiteOrders")("rating.title"), robots: { index: false } };
}

export default async function RateVisitPage({ params }: PageProps<"/[locale]/account/visits/[occurrenceId]/rate">) {
  const locale = await pageLocale();
  return <RateVisit locale={locale} params={params} />;
}

async function RateVisit({ locale, params }: { locale: Locale; params: PageProps<"/[locale]/account/visits/[occurrenceId]/rate">["params"] }) {
  const { occurrenceId } = await params;
  if (!isUuid(occurrenceId)) return <NotFoundView locale={locale} pageWidth={false} />;
  const path = `/${locale}/account/visits/${occurrenceId}/rate`;
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [visit, context] = await Promise.all([getMyVisit(access.caller, occurrenceId), displayContext(access.caller)]);
  if (!visit.ok) {
    if (visit.problem.status === 404) return <NotFoundView locale={locale} pageWidth={false} />;
    return <AccountProblem locale={locale} problem={visit.problem} returnTo={path} />;
  }
  const aspects = (visit.data.rating.aspects ?? []).map((code) => ({ code, name: aspectName(locale, code) }));
  await io();
  return (
    <RateVisitView
      locale={locale}
      visit={visit.data}
      display={context.display}
      // One key per page shown: a repeated submit rates once.
      form={<RateVisitForm locale={locale} occurrenceId={occurrenceId} aspects={aspects} initialKey={crypto.randomUUID()} />}
    />
  );
}
