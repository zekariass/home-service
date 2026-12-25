import { createTranslator, type Locale } from "@home-service/i18n";
import type { Metadata } from "next";
import { notFound } from "next/navigation";
import { Suspense } from "react";

import { accountAccess } from "@/features/account/access";
import { AccountProblem } from "@/features/account/AccountStates";
import { AddressForm } from "@/features/addresses/AddressForm";
import { AddressPageFrame } from "@/features/addresses/AddressPageFrame";
import { addressFormModel } from "@/features/addresses/model";
import { addressReference } from "@/features/addresses/reference";
import { ErrorState, LoadingState, NotConfiguredState } from "@/features/shell/States";
import { getMyAddress } from "@/lib/api/customer";
import { pageLocale } from "@/lib/i18n/server";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export async function generateMetadata(): Promise<Metadata> {
  const locale = await pageLocale();
  return { title: createTranslator(locale, "websiteAccount")("addresses.editTitle"), robots: { index: false } };
}

export default async function EditAddressPage({ params }: PageProps<"/[locale]/account/addresses/[addressId]">) {
  // The address ID is known only at request time: it is read inside <Suspense>.
  const locale = await pageLocale();
  return (
    <AddressPageFrame locale={locale} title={createTranslator(locale, "websiteAccount")("addresses.editTitle")}>
      <Suspense fallback={<LoadingState locale={locale} />}>
        <EditAddress locale={locale} params={params} />
      </Suspense>
    </AddressPageFrame>
  );
}

async function EditAddress({ locale, params }: { locale: Locale; params: PageProps<"/[locale]/account/addresses/[addressId]">["params"] }) {
  const { addressId } = await params;
  if (!UUID.test(addressId)) notFound();
  const path = `/${locale}/account/addresses/${addressId}`;
  const access = await accountAccess(locale, path);
  if (access.kind === "not-configured") return <NotConfiguredState locale={locale} />;
  const [address, reference] = await Promise.all([getMyAddress(access.caller, addressId), addressReference(access.session.market)]);
  if (!address.ok) {
    if (address.problem.status === 404) notFound();
    return <AccountProblem locale={locale} problem={address.problem} returnTo={path} />;
  }
  if (reference === null) return <ErrorState locale={locale} />;
  const { id, lockVersion, label, values, isDefault } = address.data;
  return (
    <AddressForm
      locale={locale}
      model={addressFormModel(locale, reference.schema, reference.cities, reference.subCities)}
      address={{ id, lockVersion, label, values, isDefault }}
      idempotencyKey={null}
    />
  );
}
