import { createTranslator, isLocale, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { io } from "next/cache";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AddressPageFrame } from "@/features/addresses/AddressPageFrame";
import { AddressForm } from "@/features/addresses/AddressForm";
import { addressFormModel } from "@/features/addresses/model";
import { addressReference } from "@/features/addresses/reference";
import { ErrorState, LoadingState, NotConfiguredState } from "@/features/shell/States";

export async function generateMetadata({ params }: PageProps<"/[locale]/account/addresses/new">): Promise<Metadata> {
  const { locale } = await params;
  if (!isLocale(locale)) return {};
  return { title: createTranslator(locale, "websiteAccount")("addresses.newTitle"), robots: { index: false } };
}

export default async function NewAddressPage({ params }: PageProps<"/[locale]/account/addresses/new">) {
  const { locale } = await params;
  if (!isLocale(locale)) notFound();
  return (
    <AddressPageFrame locale={locale} title={createTranslator(locale, "websiteAccount")("addresses.newTitle")}>
      <Suspense fallback={<LoadingState locale={locale} />}>
        <NewAddress locale={locale} />
      </Suspense>
    </AddressPageFrame>
  );
}

async function NewAddress({ locale }: { locale: Locale }) {
  const access = await accountAccess(locale, `/${locale}/account/addresses/new`);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const reference = await addressReference(access.session.market);
  if (reference === null) return <ErrorState locale={locale} />;
  // One key per form shown: a repeated submit of this form creates the address once.
  await io();
  const idempotencyKey = crypto.randomUUID();
  return (
    <AddressForm
      locale={locale}
      model={addressFormModel(locale, reference.schema, reference.cities, reference.subCities)}
      address={null}
      idempotencyKey={idempotencyKey}
    />
  );
}
