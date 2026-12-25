import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { addressListStatus, AddressListView } from "@/features/addresses/AddressListView";
import { addressFormModel } from "@/features/addresses/model";
import { addressReference } from "@/features/addresses/reference";
import { LoadingState, NotConfiguredState } from "@/features/shell/States";
import { listMyAddresses } from "@/lib/api/customer";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/addresses">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteAccount")("addresses.title"), robots: { index: false } };
}

export default async function AddressesPage({ params, searchParams }: PageProps<"/[locale]/account/addresses">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <Suspense fallback={<LoadingState locale={locale} />}>
      <Addresses locale={locale} searchParams={searchParams} />
    </Suspense>
  );
}

async function Addresses({ locale, searchParams }: { locale: Locale; searchParams: Promise<Record<string, string | string[] | undefined>> }) {
  const path = `/${locale}/account/addresses`;
  const [{ status }, access] = await Promise.all([searchParams, accountAccess(locale, path)]);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [addresses, reference] = await Promise.all([listMyAddresses(access.caller), addressReference(access.session.market)]);
  if (!addresses.ok) return <AccountProblem locale={locale} problem={addresses.problem} returnTo={path} />;
  const model = reference === null ? null : addressFormModel(locale, reference.schema, reference.cities, reference.subCities);
  return <AddressListView locale={locale} addresses={addresses.data.items} model={model} status={addressListStatus(status)} />;
}
