import { createTranslator, type Locale } from "@home-service/i18n/website";
import type { Metadata } from "next";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { displayContext, locationSummarizer, requestTime } from "@/features/requests/display";
import { requestPageStatus } from "@/features/requests/outcome";
import { RequestView } from "@/features/requests/RequestView";
import { NotFoundView } from "@/features/shell/NotFoundView";
import { NotConfiguredState } from "@/features/shell/States";
import { getMyRequest } from "@/lib/api/booking";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";
import { loadCatalogueNames } from "@/lib/catalogue/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websiteRequests")("details.pageTitle"), robots: { index: false } };
}

export default async function RequestPage({ params, searchParams }: PageProps<"/[locale]/account/requests/[requestId]">) {
  const locale = await pageLocale();
  return <Request locale={locale} params={params} searchParams={searchParams} />;
}

async function Request({ locale, params, searchParams }: { locale: Locale; params: PageProps<"/[locale]/account/requests/[requestId]">["params"]; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const { requestId } = await params;
  if (!isUuid(requestId)) return <NotFoundView locale={locale} pageWidth={false} />;
  const path = `/${locale}/account/requests/${requestId}`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [request, context, summarize] = await Promise.all([getMyRequest(access.caller, requestId), displayContext(access.caller), locationSummarizer(locale, access.session.market)]);
  if (!request.ok) {
    if (request.problem.status === 404) return <NotFoundView locale={locale} pageWidth={false} />;
    return <AccountProblem locale={locale} problem={request.problem} returnTo={path} />;
  }
  const names = await loadCatalogueNames(locale, access.session.market, [request.data.serviceCode]);
  const now = await requestTime();
  return (
    <RequestView
      locale={locale}
      request={request.data}
      names={names}
      location={request.data.serviceAddress === undefined ? null : summarize(request.data.serviceAddress.values)}
      timeZone={context.timeZone}
      display={context.display}
      now={now}
      status={requestPageStatus(query.status)}
    />
  );
}
