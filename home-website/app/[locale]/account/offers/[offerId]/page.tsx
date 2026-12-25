import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { displayContext, locationSummarizer, requestTime } from "@/features/requests/display";
import { OfferView } from "@/features/requests/OfferView";
import { requestPageStatus } from "@/features/requests/outcome";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyOffer, getMyRequest } from "@/lib/api/booking";
import { isUuid } from "@/lib/api/ids";
import { pageLocale } from "@/lib/i18n/server";
import { loadCatalogueNames } from "@/lib/catalogue/server";

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websiteRequests")("offer.title"), robots: { index: false } };
}

export default async function OfferPage({ params, searchParams }: PageProps<"/[locale]/account/offers/[offerId]">) {
  // The ID is known only at request time: it is read inside <Suspense>.
  const locale = await pageLocale();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Offer locale={locale} params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function Offer({ locale, params, searchParams }: { locale: Locale; params: PageProps<"/[locale]/account/offers/[offerId]">["params"]; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const { offerId } = await params;
  if (!isUuid(offerId)) notFound();
  const path = `/${locale}/account/offers/${offerId}`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [offer, context, summarize] = await Promise.all([getMyOffer(access.caller, offerId), displayContext(access.caller), locationSummarizer(locale, access.session.market)]);
  if (!offer.ok) {
    if (offer.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={offer.problem} returnTo={path} />;
  }
  // The request gives the reference for the breadcrumbs and the service location; the offer shows without it.
  const [request, names] = await Promise.all([
    getMyRequest(access.caller, offer.data.requestId),
    loadCatalogueNames(locale, access.session.market, [...new Set(offer.data.versions.map((version) => version.serviceCode))]),
  ]);
  const address = request.ok ? request.data.serviceAddress : undefined;
  const now = await requestTime();
  return (
    <OfferView
      locale={locale}
      offer={offer.data}
      request={request.ok ? request.data : null}
      names={names}
      location={address === undefined ? null : summarize(address.values)}
      display={context.display}
      now={now}
      status={requestPageStatus(query.status)}
    />
  );
}
