import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { hasCheckInCode, hasCompletion } from "@/features/orders/model";
import { visitPageStatus, VisitView, type CheckInCodeState } from "@/features/orders/VisitView";
import { displayContext } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyCheckInCode, getMyVisit, getMyVisitCompletion } from "@/lib/api/fulfilment";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";
import { getMyAgreement } from "@/lib/api/scheduling";
import { loadCatalogueNames } from "@/lib/catalogue/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websiteOrders")("visit.pageTitle"), robots: { index: false } };
}

/*
 * One visit. The check-in code is read here, on the server, for the signed-in customer only, and
 * goes into this page alone: the page is rendered for each request and sent with Cache-Control
 * no-store (scripts/smoke-production.mjs checks it), never into a URL or a log.
 */
export default async function VisitPage({ params, searchParams }: PageProps<"/[locale]/account/visits/[occurrenceId]">) {
  // The ID is known only at request time: it is read inside <Suspense>.
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Visit locale={locale} params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function Visit({ locale, params, searchParams }: { locale: Locale; params: PageProps<"/[locale]/account/visits/[occurrenceId]">["params"]; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const { occurrenceId } = await params;
  if (!isUuid(occurrenceId)) notFound();
  const path = `/${locale}/account/visits/${occurrenceId}`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [visit, context] = await Promise.all([getMyVisit(access.caller, occurrenceId), displayContext(access.caller)]);
  if (!visit.ok) {
    if (visit.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={visit.problem} returnTo={path} />;
  }
  const status = visit.data.occurrenceStatus;
  const [code, completion, agreement] = await Promise.all([
    hasCheckInCode(status) ? getMyCheckInCode(access.caller, occurrenceId) : null,
    hasCompletion(status) ? getMyVisitCompletion(access.caller, occurrenceId) : null,
    visit.data.agreementId === undefined ? null : getMyAgreement(access.caller, visit.data.agreementId),
  ]);
  const checkInCode: CheckInCodeState =
    code === null ? { kind: "none" } : code.ok ? { kind: "code", code: code.data } : code.problem.status === 403 ? { kind: "recipient-only" } : { kind: "unavailable" };
  const names = await loadCatalogueNames(locale, access.session.market, agreement?.ok ? [agreement.data.serviceCode] : []);
  return (
    <VisitView
      locale={locale}
      visit={visit.data}
      agreement={agreement?.ok ? { reference: agreement.data.reference, serviceCode: agreement.data.serviceCode, ...(agreement.data.variantCode !== undefined ? { variantCode: agreement.data.variantCode } : {}) } : null}
      names={names}
      checkInCode={checkInCode}
      completion={completion?.ok ? completion.data : null}
      display={context.display}
      status={visitPageStatus(query.status)}
    />
  );
}
