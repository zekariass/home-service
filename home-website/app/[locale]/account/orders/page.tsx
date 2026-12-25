import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { OrdersView } from "@/features/orders/OrdersView";
import { displayContext } from "@/features/requests/display";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { listMyVisits, type VisitPeriod } from "@/lib/api/fulfilment";
import { cursorOf } from "@/lib/api/ids";
import { listMyAgreements } from "@/lib/api/scheduling";
import { loadCatalogueNames } from "@/lib/catalogue/server";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/orders">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteOrders")("orders.title"), robots: { index: false } };
}

export default async function OrdersPage({ params, searchParams }: PageProps<"/[locale]/account/orders">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Orders locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function Orders({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const path = `/${locale}/account/orders`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const period: VisitPeriod = query.period === "past" ? "PAST" : "UPCOMING";
  const cursor = cursorOf(query.cursor);
  const [visits, upcoming, agreements, context, names] = await Promise.all([
    listMyVisits(access.caller, { period, cursor }),
    // The next visit: the first upcoming one, also on the Past tab and on later pages.
    period === "UPCOMING" && cursor === null ? null : listMyVisits(access.caller, { period: "UPCOMING", limit: 1 }),
    listMyAgreements(access.caller, cursorOf(query.orders)),
    displayContext(access.caller),
    loadCatalogueNames(locale, access.session.market),
  ]);
  // A refused session ends the page; any other failure leaves out only the part it was for.
  for (const result of [visits, upcoming, agreements]) {
    if (result !== null && !result.ok && result.problem.status === 401) return <AccountProblem locale={locale} problem={result.problem} returnTo={path} />;
  }
  if (!visits.ok && !agreements.ok) return <AccountProblem locale={locale} problem={visits.problem} returnTo={path} />;
  const nextSource = upcoming ?? visits;
  return (
    <OrdersView
      locale={locale}
      period={period}
      visits={visits.ok ? visits.data.items : null}
      nextCursor={visits.ok ? (visits.data.nextCursor ?? null) : null}
      nextVisit={nextSource.ok ? (nextSource.data.items[0] ?? null) : null}
      agreements={agreements.ok ? agreements.data.items : null}
      agreementsCursor={agreements.ok ? (agreements.data.nextCursor ?? null) : null}
      names={names}
      display={context.display}
    />
  );
}
