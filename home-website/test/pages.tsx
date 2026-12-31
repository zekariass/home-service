import type { Locale } from "@home-service/i18n/website";
import { AppRouterContext, type AppRouterInstance } from "next/dist/shared/lib/app-router-context.shared-runtime";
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

import { AgreementView } from "@/features/orders/AgreementView";
import { OrdersView } from "@/features/orders/OrdersView";
import { RateVisitForm } from "@/features/orders/VisitForms";
import { aspectName, RateVisitView, VisitView } from "@/features/orders/VisitView";
import { OfferView } from "@/features/requests/OfferView";
import { RequestListView } from "@/features/requests/RequestListView";
import { RequestView } from "@/features/requests/RequestView";
import { LinkCheckoutView, LinkProblemView, LinkShell, type LinkProblem } from "@/features/payment-link/LinkViews";
import { catalogueNames } from "@/lib/catalogue/server";
import { DEFAULT_DISPLAY } from "@/lib/format/when";

import { AttemptUncheckedView, AttemptView, type AttemptLinks } from "@/features/payments/AttemptView";
import { InvoiceCheckoutView } from "@/features/payments/InvoiceCheckoutView";
import { InvoiceListView, InvoiceView } from "@/features/payments/InvoicesView";
import { IDLE_PAY_FORM, methodNameOf, type PayFormState } from "@/features/payments/model";
import { ReceiptListView, ReceiptView } from "@/features/payments/ReceiptsView";

import * as booking from "./booking-fixtures";
import * as pay from "./payment-fixtures";
import { NOW } from "./fixtures";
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

/** The App Router's context, which client components that refresh the page (StatusPoller) read. */
const router = { back: () => {}, forward: () => {}, refresh: () => {}, push: () => {}, replace: () => {}, prefetch: () => {} } as unknown as AppRouterInstance;

function shell(locale: Locale, path: string, signedIn: boolean, content: ReactNode): string {
  return `<!DOCTYPE html>${renderToStaticMarkup(
    <AppRouterContext.Provider value={router}>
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
      </html>
    </AppRouterContext.Provider>,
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
const names = (locale: Locale) => catalogueNames(locale, [booking.houseCleaning], [booking.houseCleaningDetail]);
const ETHIOPIAN = { calendar: "ETHIOPIAN", showLocalTime: true } as const;
const DATES = { display: DEFAULT_DISPLAY, timeZone: "Africa/Addis_Ababa" } as const;
const PAY_KEY = "0195c0de-0000-7000-8000-00000000abce";
/** The key of a request that may have started a payment: not the page's own key. */
export const UNCERTAIN_KEY = "0195c0de-0000-7000-8000-00000000abcd";

function checkoutPage(locale: Locale, checkout: typeof pay.checkout, initialState?: PayFormState) {
  const path = `/${locale}/account/invoices/${pay.PAY_IDS.invoice}/pay`;
  return account(
    locale,
    path,
    <InvoiceCheckoutView locale={locale} invoiceId={pay.PAY_IDS.invoice} checkout={checkout} notice={null} method={null} phone="+251 900 000 001" initialKey={PAY_KEY} dates={DATES} initialState={initialState} />,
  );
}

function attemptPage(locale: Locale, progress: ReturnType<typeof pay.progress>, auto = true) {
  const path = `/${locale}/account/invoices/${pay.PAY_IDS.invoice}/payments/${progress.attempt.id}`;
  const links: AttemptLinks = {
    self: path,
    autoOff: `${path}?auto=off`,
    autoOn: path,
    resend: `/${locale}/account/invoices/${pay.PAY_IDS.invoice}/pay?method=${progress.attempt.method}`,
    checkout: `/${locale}/account/invoices/${pay.PAY_IDS.invoice}/pay`,
    done: { href: `/${locale}/account/receipts`, label: "See your receipts" },
  };
  return account(
    locale,
    path,
    <AttemptView locale={locale} progress={progress} methodName={methodNameOf(locale, progress.attempt.method, pay.methods)} now={NOW} auto={auto} links={links} when={progress.attempt.confirmedAt === undefined ? null : "Tue, Jan 5 · 9:58 AM"} />,
  );
}

/** A payment-link page (app/pay/[slug]/layout.tsx): its own document, no website header or account. */
function linkDocument(locale: Locale, path: string, content: ReactNode): string {
  return `<!DOCTYPE html>${renderToStaticMarkup(
    <AppRouterContext.Provider value={router}>
      <html lang={locale}>
        {/* eslint-disable-next-line @next/next/no-head-element */}
        <head>
          <title>home-service</title>
        </head>
        <body>
          <LinkShell locale={locale} path={path}>
            {content}
          </LinkShell>
        </body>
      </html>
    </AppRouterContext.Provider>,
  )}`;
}

export const LINK_EXPIRES_AT = "2027-01-12T06:00:00Z";
/** A link's token fingerprint (features/payment-link/token.ts), fake. */
export const LINK_FINGERPRINT = "fp_EXAMPLE1";

function linkCheckoutPage(locale: Locale, checkout: typeof pay.checkout, initialState?: PayFormState, linkChanged = false) {
  return linkDocument(
    locale,
    `/pay/${locale}/checkout`,
    <LinkCheckoutView
      locale={locale}
      data={{ link: { expiresAt: LINK_EXPIRES_AT }, checkout }}
      notice={null}
      method={null}
      initialKey={PAY_KEY}
      fingerprint={LINK_FINGERPRINT}
      linkChanged={linkChanged}
      validUntil="Tue, Jan 12 · 9:00 AM"
      initialState={initialState}
    />,
  );
}

function linkAttemptPage(locale: Locale, progress: ReturnType<typeof pay.progress>) {
  const path = `/pay/${locale}/attempts/${progress.attempt.id}?link=${LINK_FINGERPRINT}`;
  const paid = progress.checkoutState === "PAID";
  const links: AttemptLinks = {
    self: path,
    autoOff: `${path}&auto=off`,
    autoOn: path,
    resend: paid ? null : `/pay/${locale}/checkout?method=${progress.attempt.method}`,
    checkout: paid ? null : `/pay/${locale}/checkout`,
    done: { href: `/pay/${locale}/checkout`, label: "See the invoice" },
  };
  return linkDocument(
    locale,
    path,
    <AttemptView locale={locale} progress={progress} methodName={methodNameOf(locale, progress.attempt.method, pay.methods)} now={NOW} auto links={links} when={progress.attempt.confirmedAt === undefined ? null : "Tue, Jan 5 · 9:58 AM"} />,
  );
}

const linkProblem = (locale: Locale, problem: LinkProblem, extra: { retryAfterSeconds?: number; reference?: string } = {}) =>
  linkDocument(locale, `/pay/${locale}/checkout`, <LinkProblemView locale={locale} problem={problem} retryHref={`/pay/${locale}/checkout`} {...extra} />);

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
  // P1.W1b: requests, offers, orders and visits.
  requests: (locale) =>
    account(
      locale,
      `/${locale}/account/requests`,
      <RequestListView locale={locale} requests={booking.requestSummaries} nextCursor="cursor-2" names={names(locale)} timeZone="Africa/Addis_Ababa" display={DEFAULT_DISPLAY} />,
    ),
  "requests empty": (locale) =>
    account(locale, `/${locale}/account/requests`, <RequestListView locale={locale} requests={[]} nextCursor={null} names={names(locale)} timeZone="Africa/Addis_Ababa" display={DEFAULT_DISPLAY} />),
  "request under review": (locale) =>
    account(
      locale,
      `/${locale}/account/requests/${booking.IDS.request}`,
      <RequestView locale={locale} request={booking.requestUnderReview} names={names(locale)} location="Example sub-city, Example city" timeZone="Africa/Addis_Ababa" display={DEFAULT_DISPLAY} now={NOW} status="replied" />,
    ),
  "request clarification": (locale) =>
    account(
      locale,
      `/${locale}/account/requests/${booking.IDS.request}`,
      <RequestView locale={locale} request={booking.requestClarification} names={names(locale)} location={null} timeZone="Africa/Addis_Ababa" display={ETHIOPIAN} now={NOW} status={null} />,
    ),
  "offer ready": (locale) =>
    account(
      locale,
      `/${locale}/account/offers/${booking.IDS.offer}`,
      <OfferView locale={locale} offer={booking.offer} request={booking.requestOffered} names={names(locale)} location="Example sub-city, Example city" display={DEFAULT_DISPLAY} now={NOW} status={null} />,
    ),
  "offer expired": (locale) =>
    account(
      locale,
      `/${locale}/account/offers/${booking.IDS.offer}`,
      <OfferView locale={locale} offer={booking.expiredOffer} request={null} names={names(locale)} location={null} display={ETHIOPIAN} now={NOW} status={null} />,
    ),
  orders: (locale) =>
    account(
      locale,
      `/${locale}/account/orders`,
      <OrdersView
        locale={locale}
        period="UPCOMING"
        visits={[booking.visitSummary]}
        nextCursor="cursor-2"
        nextVisit={booking.visitSummary}
        agreements={[booking.agreementSummary]}
        agreementsCursor="orders-2"
        names={names(locale)}
        display={DEFAULT_DISPLAY}
      />,
    ),
  "orders past": (locale) =>
    account(
      locale,
      `/${locale}/account/orders`,
      <OrdersView locale={locale} period="PAST" visits={[booking.pastVisitSummary]} nextCursor={null} nextVisit={null} agreements={[]} agreementsCursor={null} names={names(locale)} display={ETHIOPIAN} />,
    ),
  order: (locale) =>
    account(
      locale,
      `/${locale}/account/orders/${booking.IDS.agreement}`,
      <AgreementView locale={locale} agreement={booking.agreement} visits={[booking.visitSummary]} names={names(locale)} location="Example sub-city, Example city" display={DEFAULT_DISPLAY} />,
    ),
  "visit with check-in code": (locale) =>
    account(
      locale,
      `/${locale}/account/visits/${booking.IDS.visit}`,
      <VisitView
        locale={locale}
        visit={booking.visit}
        agreement={{ reference: "OR-EXAMPLE1", serviceCode: "house-cleaning", variantCode: "deep" }}
        names={names(locale)}
        checkInCode={{ kind: "code", code: booking.checkInCode }}
        completion={null}
        display={DEFAULT_DISPLAY}
        status={null}
      />,
    ),
  "visit completed": (locale) =>
    account(
      locale,
      `/${locale}/account/visits/${booking.IDS.pastVisit}`,
      <VisitView
        locale={locale}
        visit={booking.completedVisit}
        agreement={null}
        names={names(locale)}
        checkInCode={{ kind: "none" }}
        completion={booking.completion}
        display={ETHIOPIAN}
        status="confirmed"
      />,
    ),
  "rate visit": (locale) =>
    account(
      locale,
      `/${locale}/account/visits/${booking.IDS.pastVisit}/rate`,
      <RateVisitView
        locale={locale}
        visit={booking.completedVisit}
        display={DEFAULT_DISPLAY}
        form={
          <RateVisitForm
            locale={locale}
            occurrenceId={booking.IDS.pastVisit}
            aspects={["punctuality", "quality", "conduct"].map((code) => ({ code, name: aspectName(locale, code) }))}
            initialKey="0195c0de-0000-7000-8000-00000000abcf"
          />
        }
      />,
    ),
  invoices: (locale) =>
    account(locale, `/${locale}/account/invoices`, <InvoiceListView locale={locale} filter="all" invoices={[pay.invoiceSummary, pay.paidInvoiceSummary]} nextCursor="example-cursor" dates={DATES} />),
  "invoices empty": (locale) => account(locale, `/${locale}/account/invoices`, <InvoiceListView locale={locale} filter="toPay" invoices={[]} nextCursor={null} dates={DATES} />),
  invoice: (locale) => account(locale, `/${locale}/account/invoices/${pay.PAY_IDS.invoice}`, <InvoiceView locale={locale} invoice={pay.invoice} methods={pay.methods} dates={DATES} />),
  receipts: (locale) => account(locale, `/${locale}/account/receipts`, <ReceiptListView locale={locale} receipts={[pay.receipt]} nextCursor={null} methods={pay.methods} dates={DATES} />),
  "receipt confirmation": (locale) => account(locale, `/${locale}/account/receipts/${pay.PAY_IDS.receipt}`, <ReceiptView locale={locale} receipt={pay.receipt} methods={pay.methods} dates={DATES} />),
  "checkout payable": (locale) => checkoutPage(locale, pay.checkout),
  "checkout in progress": (locale) => checkoutPage(locale, pay.checkoutInProgress),
  "checkout paid": (locale) => checkoutPage(locale, { ...pay.checkout, state: "PAID", attempts: [], methods: [] }),
  "checkout not payable": (locale) => checkoutPage(locale, { ...pay.checkout, state: "NOT_PAYABLE", notPayableReason: "ATTEMPTS_EXHAUSTED", attempts: [], methods: [] }),
  "checkout field errors": (locale) =>
    checkoutPage(locale, pay.checkout, { ...IDLE_PAY_FORM, error: "invalid", fieldErrors: { phone: "phoneInvalid" }, inputs: { method: "fake-wallet", phone: "12" }, idempotencyKey: PAY_KEY, attempt: 1 }),
  "checkout unknown outcome": (locale) =>
    checkoutPage(locale, pay.checkout, { ...IDLE_PAY_FORM, error: "unknownOutcome", inputs: { method: "fake-wallet", phone: "0900000001" }, idempotencyKey: UNCERTAIN_KEY, locked: true, uncertain: true, reference: "0b7c2d3e-example-correlation", attempt: 1 }),
  "checkout earlier payment awaiting": (locale) =>
    checkoutPage(locale, pay.checkoutInProgress, {
      ...IDLE_PAY_FORM,
      error: "earlierAwaiting",
      inputs: { method: "fake-card", phone: "" },
      idempotencyKey: PAY_KEY,
      locked: true,
      acknowledged: true,
      earlierAttempts: [{ method: "fake-wallet", channel: "SIGNED_IN" }],
      attempt: 1,
    }),
  "payment approve on phone": (locale) => attemptPage(locale, pay.progress({})),
  "payment taking longer": (locale) => attemptPage(locale, pay.progress({ customerActionExpiresAt: new Date(NOW - 1000).toISOString() })),
  "payment redirect": (locale) => attemptPage(locale, pay.progress({ method: "fake-card", customerAction: "REDIRECT", checkoutUrl: "https://checkout.example.test/pay/example-session" })),
  "payment confirming": (locale) => attemptPage(locale, pay.progress({ status: "VERIFICATION_PENDING" }), false),
  "payment paid": (locale) => attemptPage(locale, pay.progress({ status: "SUCCEEDED", confirmedAt: "2027-01-05T06:58:30Z" })),
  "payment failed": (locale) => attemptPage(locale, pay.progress({ status: "FAILED", failureReason: "INSUFFICIENT_FUNDS" })),
  "payment expired": (locale) => attemptPage(locale, pay.progress({ status: "EXPIRED" })),
  "payment duplicate": (locale) => attemptPage(locale, pay.progress({ status: "DUPLICATE" }, { checkoutState: "PAID" })),
  "payment status unchecked": (locale) => {
    const path = `/${locale}/account/invoices/${pay.PAY_IDS.invoice}/payments/${pay.PAY_IDS.attempt}`;
    return account(locale, path, <AttemptUncheckedView locale={locale} auto links={{ self: path, autoOff: `${path}?auto=off`, autoOn: path }} retryAfterSeconds={null} reference="0b7c2d3e-example-correlation" />);
  },
  "link checkout": (locale) => linkCheckoutPage(locale, pay.checkout),
  "link checkout in progress": (locale) => linkCheckoutPage(locale, pay.checkoutInProgress),
  "link checkout paid": (locale) => linkCheckoutPage(locale, { ...pay.checkout, state: "PAID", attempts: [], methods: [] }),
  "link checkout not payable": (locale) => linkCheckoutPage(locale, { ...pay.checkout, state: "NOT_PAYABLE", notPayableReason: "ATTEMPTS_EXHAUSTED", attempts: [], methods: [] }),
  "link checkout unknown outcome": (locale) =>
    linkCheckoutPage(locale, pay.checkout, { ...IDLE_PAY_FORM, error: "unknownOutcome", inputs: { method: "fake-wallet", phone: "0900000001" }, idempotencyKey: UNCERTAIN_KEY, locked: true, uncertain: true, reference: "0b7c2d3e-example-correlation", attempt: 1 }),
  "link checkout changed": (locale) => linkCheckoutPage(locale, pay.checkout, undefined, true),
  "link payment approve on phone": (locale) => linkAttemptPage(locale, pay.progress({})),
  "link payment taking longer": (locale) => linkAttemptPage(locale, pay.progress({ customerActionExpiresAt: new Date(NOW - 1000).toISOString() })),
  "link payment confirming": (locale) => linkAttemptPage(locale, pay.progress({ status: "PROCESSING" })),
  "link payment paid": (locale) => linkAttemptPage(locale, pay.progress({ status: "SUCCEEDED", confirmedAt: "2027-01-05T06:58:30Z" })),
  "link payment failed": (locale) => linkAttemptPage(locale, pay.progress({ status: "FAILED", failureReason: "DECLINED" })),
  "link payment expired": (locale) => linkAttemptPage(locale, pay.progress({ status: "EXPIRED" })),
  "link expired": (locale) => linkProblem(locale, "expired"),
  "link invalid": (locale) => linkProblem(locale, "invalid"),
  "link missing": (locale) => linkProblem(locale, "missing"),
  "link too many requests": (locale) => linkProblem(locale, "tooManyRequests", { retryAfterSeconds: 120 }),
  "link error": (locale) => linkProblem(locale, "error", { reference: "0b7c2d3e-example-correlation" }),
  "link expired pending": (locale) => linkProblem(locale, "expiredPending"),
  "link other link": (locale) => linkProblem(locale, "otherLink"),
  "link payment unchecked": (locale) => {
    const path = `/pay/${locale}/attempts/${pay.PAY_IDS.attempt}?link=${LINK_FINGERPRINT}`;
    return linkDocument(locale, path, <AttemptUncheckedView locale={locale} auto links={{ self: path, autoOff: `${path}&auto=off`, autoOn: path }} retryAfterSeconds={30} reference="0b7c2d3e-example-correlation" />);
  },
};
