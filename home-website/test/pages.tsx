import type { Locale } from "@home-service/i18n";
import type { ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";

import styles from "@/features/account/Account.module.css";
import { AccountNavList } from "@/features/account/AccountNav";
import { AddressForm } from "@/features/addresses/AddressForm";
import { AddressListView } from "@/features/addresses/AddressListView";
import { addressFormModel } from "@/features/addresses/model";
import { LandingView } from "@/features/landing/LandingView";
import { OverviewView } from "@/features/account/OverviewView";
import { SettingsView } from "@/features/settings/SettingsView";
import { LanguageLinks } from "@/features/shell/LanguageSwitch";
import { MarketChip } from "@/features/shell/MarketChip";
import { AccountLink, SiteFooter, SiteHeader, SkipLink } from "@/features/shell/SiteHeader";
import { CodeForm } from "@/features/sign-in/CodeForm";
import { PhoneForm } from "@/features/sign-in/PhoneForm";
import { LockedView, SignInCard } from "@/features/sign-in/SignInViews";
import type { CustomerProfile, DataRequest, SavedAddress } from "@/lib/api/customer";

import { addressSchema, cities, ethiopia, subCities } from "./market-fixtures";

/*
 * The website's main pages as the browser gets them: the root layout's shell (skip link, header,
 * main, footer) around each page's view, rendered to HTML with the same components the routes use.
 * The routes add only data loading (cookies, API calls) around these views.
 */

export const profile: CustomerProfile = {
  id: "01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f",
  marketCode: "ET",
  phoneNumber: "+251900000001",
  firstName: "Example",
  emailVerified: false,
  language: "en",
  calendarDisplay: "GREGORIAN",
  showLocalTime: true,
  createdAt: "2027-01-05T07:00:00Z",
  updatedAt: "2027-01-05T07:00:00Z",
  lockVersion: 2,
};

export const homeAddress: SavedAddress = {
  id: "0195c0de-0000-7000-8000-0000000000a1",
  label: "Home",
  values: {
    location: "9.0000,38.7500",
    city: cities[0]!.id,
    sub_city: subCities.get(cities[0]!.id)![0]!.id,
    woreda: "03",
    landmark: "Example: behind the example building, blue gate",
  },
  coverage: { covered: true, zoneId: "01a2a7ec-220b-7d81-a9ce-c1ff83b759d3" },
  isDefault: true,
  createdAt: "2027-01-05T07:05:00Z",
  updatedAt: "2027-01-05T07:05:00Z",
  lockVersion: 0,
};

export const otherAddress: SavedAddress = { ...homeAddress, id: "0195c0de-0000-7000-8000-0000000000a2", label: "Example office", isDefault: false, coverage: { covered: false } };

export const dataRequest: DataRequest = {
  id: "0195c0de-0000-7000-8000-0000000000d1",
  reference: "DR-EXAMPLE1",
  kind: "DATA_COPY",
  status: "RECEIVED",
  createdAt: "2027-01-05T07:10:00Z",
  updatedAt: "2027-01-05T07:10:00Z",
  lockVersion: 0,
};

function shell(locale: Locale, path: string, signedIn: boolean, content: ReactNode): string {
  return `<!DOCTYPE html>${renderToStaticMarkup(
    <html lang={locale}>
      {/* A whole document, as the root layout renders it (Next.js writes the real head). */}
      {/* eslint-disable-next-line @next/next/no-head-element */}
      <head>
        <title>home-service</title>
      </head>
      <body>
        <SkipLink locale={locale} />
        <SiteHeader
          locale={locale}
          market={<MarketChip locale={locale} context={{ code: "ET", fixedBySession: signedIn, markets: [ethiopia] }} />}
          languageSwitch={<LanguageLinks locale={locale} pathname={path} />}
          account={<AccountLink locale={locale} signedIn={signedIn} />}
        />
        <main id="main-content" tabIndex={-1}>
          {content}
        </main>
        <SiteFooter locale={locale} />
      </body>
    </html>,
  )}`;
}

function account(locale: Locale, path: string, content: ReactNode): string {
  return shell(
    locale,
    path,
    true,
    <div className={`page-width ${styles.layout}`}>
      <AccountNavList locale={locale} pathname={path} />
      <div className={styles.content}>{content}</div>
    </div>,
  );
}

const model = (locale: Locale) => addressFormModel(locale, addressSchema, cities, subCities);

/** Each main page, by name, in one language. */
export const mainPages: Record<string, (locale: Locale) => string> = {
  landing: (locale) => shell(locale, `/${locale}`, false, <LandingView locale={locale} />),
  "sign-in phone": (locale) =>
    shell(
      locale,
      `/${locale}/sign-in`,
      false,
      <SignInCard title="Sign in" lead="Lead">
        <PhoneForm locale={locale} next={`/${locale}/account`} callingCode="251" expired={false} />
      </SignInCard>,
    ),
  "sign-in code": (locale) =>
    shell(
      locale,
      `/${locale}/sign-in/code`,
      false,
      <SignInCard title="Code">
        <CodeForm locale={locale} codeLength={6} resendInSeconds={42} resent={false} />
      </SignInCard>,
    ),
  "sign-in locked": (locale) => shell(locale, `/${locale}/sign-in/locked`, false, <LockedView locale={locale} minutes={15} />),
  "account overview": (locale) => account(locale, `/${locale}/account`, <OverviewView locale={locale} profile={profile} addressCount={2} />),
  addresses: (locale) =>
    account(locale, `/${locale}/account/addresses`, <AddressListView locale={locale} addresses={[homeAddress, otherAddress]} model={model(locale)} status="saved" />),
  "addresses empty": (locale) => account(locale, `/${locale}/account/addresses`, <AddressListView locale={locale} addresses={[]} model={model(locale)} status={null} />),
  "new address": (locale) =>
    account(
      locale,
      `/${locale}/account/addresses/new`,
      <>
        <h1 className="text-title-l">New address</h1>
        <AddressForm locale={locale} model={model(locale)} address={null} idempotencyKey="0195c0de-0000-7000-8000-00000000abcd" />
      </>,
    ),
  "edit address": (locale) =>
    account(
      locale,
      `/${locale}/account/addresses/${homeAddress.id}`,
      <>
        <h1 className="text-title-l">Edit address</h1>
        <AddressForm locale={locale} model={model(locale)} address={homeAddress} idempotencyKey={null} />
      </>,
    ),
  settings: (locale) =>
    account(
      locale,
      `/${locale}/account/settings`,
      <SettingsView
        locale={locale}
        profile={profile}
        languages={[
          { code: "am", name: "አማርኛ" },
          { code: "en", name: "English" },
        ]}
        timeZone="Africa/Addis_Ababa"
        dataRequests={[dataRequest]}
        status={null}
        reference={null}
        idempotencyKey="0195c0de-0000-7000-8000-00000000abce"
      />,
    ),
};
