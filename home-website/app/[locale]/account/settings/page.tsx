import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { io } from "next/cache";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { settingsStatus, SettingsView } from "@/features/settings/SettingsView";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyCustomerProfile, listMyDataRequests } from "@/lib/api/customer";
import { activeMarkets } from "@/lib/market/server";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/settings">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteAccount")("settings.title"), robots: { index: false } };
}

export default async function SettingsPage({ params, searchParams }: PageProps<"/[locale]/account/settings">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Settings locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function Settings({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const path = `/${locale}/account/settings`;
  const [query, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [profile, dataRequests, markets] = await Promise.all([getMyCustomerProfile(access.caller), listMyDataRequests(access.caller), activeMarkets()]);
  if (!profile.ok) return <AccountProblem locale={locale} problem={profile.problem} returnTo={path} />;
  const market = markets?.find((candidate) => candidate.code === profile.data.marketCode);
  // The market's languages, each named in its own language when the website has it.
  const languages = (market?.languages ?? [{ code: profile.data.language, name: profile.data.language }]).map((language) => ({
    code: language.code,
    name: isLocale(language.code) ? createTranslator(language.code, "websiteShell")(`language.${language.code}`) : language.name,
  }));
  await io();
  return (
    <SettingsView
      locale={locale}
      profile={profile.data}
      languages={languages}
      timeZone={market?.timeZone ?? "UTC"}
      dataRequests={dataRequests.ok ? dataRequests.data.items : null}
      status={settingsStatus(query.status)}
      reference={typeof query.reference === "string" ? query.reference : null}
      // One key per page shown: a repeated submit makes the request once.
      idempotencyKey={crypto.randomUUID()}
    />
  );
}
