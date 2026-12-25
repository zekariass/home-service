import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { AgreementView } from "@/features/orders/AgreementView";
import { displayContext, locationSummarizer } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { listMyVisits } from "@/lib/api/fulfilment";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";
import { getMyAgreement } from "@/lib/api/scheduling";
import { loadCatalogueNames } from "@/lib/catalogue/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websiteOrders")("agreementPage.title"), robots: { index: false } };
}

export default async function AgreementPage({ params }: PageProps<"/[locale]/account/orders/[agreementId]">) {
  // The ID is known only at request time: it is read inside <Suspense>.
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Agreement locale={locale} params={params} />
    </Suspense>
  );
}

async function Agreement({ locale, params }: { locale: Locale; params: PageProps<"/[locale]/account/orders/[agreementId]">["params"] }) {
  const { agreementId } = await params;
  if (!isUuid(agreementId)) notFound();
  const path = `/${locale}/account/orders/${agreementId}`;
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [agreement, visits, context, summarize] = await Promise.all([
    getMyAgreement(access.caller, agreementId),
    listMyVisits(access.caller, { period: "UPCOMING", agreementId }),
    displayContext(access.caller),
    locationSummarizer(locale, access.session.market),
  ]);
  if (!agreement.ok) {
    if (agreement.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={agreement.problem} returnTo={path} />;
  }
  const names = await loadCatalogueNames(locale, access.session.market, [agreement.data.serviceCode]);
  return (
    <AgreementView
      locale={locale}
      agreement={agreement.data}
      visits={visits.ok ? visits.data.items : null}
      names={names}
      location={agreement.data.serviceLocation === undefined ? null : summarize(agreement.data.serviceLocation.values)}
      display={context.display}
    />
  );
}
