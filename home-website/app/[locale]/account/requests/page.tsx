import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { displayContext } from "@/features/requests/display";
import { RequestListView } from "@/features/requests/RequestListView";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { listMyRequests } from "@/lib/api/booking";
import { cursorOf } from "@/lib/api/ids";
import { loadCatalogueNames } from "@/lib/catalogue/server";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/requests">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteRequests")("list.title"), robots: { index: false } };
}

export default async function RequestsPage({ params, searchParams }: PageProps<"/[locale]/account/requests">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Requests locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function Requests({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const path = `/${locale}/account/requests`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [requests, context, names] = await Promise.all([
    listMyRequests(access.caller, cursorOf(query.cursor)),
    displayContext(access.caller),
    loadCatalogueNames(locale, access.session.market),
  ]);
  if (!requests.ok) return <AccountProblem locale={locale} problem={requests.problem} returnTo={path} />;
  return (
    <RequestListView
      locale={locale}
      requests={requests.data.items}
      nextCursor={requests.data.nextCursor ?? null}
      names={names}
      timeZone={context.timeZone}
      display={context.display}
    />
  );
}
