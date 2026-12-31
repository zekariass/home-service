import { createTranslator, isLocale, type Locale } from "@home-service/i18n/website";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { OverviewView } from "@/features/account/OverviewView";
import { NotConfiguredState } from "@/features/shell/States";
import { getMyCustomerProfile, listMyAddresses } from "@/lib/api/customer";

export async function generateMetadata({ params }: PageProps<"/[locale]/account">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteAccount")("metadata.title"), robots: { index: false } };
}

export default async function AccountPage({ params }: PageProps<"/[locale]/account">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return <Overview locale={locale} />;
}

async function Overview({ locale }: { locale: Locale }) {
  const path = `/${locale}/account`;
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [profile, addresses] = await Promise.all([getMyCustomerProfile(access.caller), listMyAddresses(access.caller)]);
  if (!profile.ok) return <AccountProblem locale={locale} problem={profile.problem} returnTo={path} />;
  return <OverviewView locale={locale} profile={profile.data} addressCount={addresses.ok ? addresses.data.items.length : null} />;
}
