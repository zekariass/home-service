import { createTranslator, locales, type Locale } from "@home-service/i18n/website";
import type { ReactNode } from "react";

import { Icon } from "@/components/ui/Icon";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { buttonClass, Notice, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { CheckoutLines, CheckoutState, CheckoutSummary, ReloadNoticeView } from "@/features/payments/CheckoutView";
import { payMethodGroups, retryMinutes, type PayFormState, type ReloadNotice } from "@/features/payments/model";
import payStyles from "@/features/payments/Payments.module.css";
import { PayForm } from "@/features/payments/PayForm";
import shellStyles from "@/features/shell/Shell.module.css";
import { SkipLink } from "@/features/shell/SiteHeader";
import type { PaymentLinkCheckout } from "@/lib/api/payment-links";

import { startLinkPayment } from "./actions";
import { linkAttemptPath, linkCheckoutPath, linkPathIn } from "./paths";

/*
 * The payment-link checkout's pages (Figma "Payment-link page" 2:7: 41:2 to 41:424). Server
 * components only, apart from the pay form and the waiting screen's poller and countdown: the
 * pages are rendered in full on the server (no Suspense, app/pay/[slug]/layout.tsx), so they work
 * without JavaScript, and they load nothing from another site. No personal data: the link's
 * checkout names no payer, recipient, address or phone number (billing.yaml).
 */

/** The page's frame: the brand, "Secure", the language links, and the footer. */
export function LinkShell({ locale, path, children }: { locale: Locale; path: string; children: ReactNode }) {
  const t = createTranslator(locale, "websitePaymentLink");
  const shell = createTranslator(locale, "websiteShell");
  return (
    <>
      <SkipLink locale={locale} />
      <header className={shellStyles.header}>
        <div className={`page-width ${shellStyles.bar}`}>
          <span className={`text-title-s ${shellStyles.brand}`}>{shell("brand.name")}</span>
          <span className={`text-label-m ${payStyles.secureBadge}`}>
            <Icon name="lock-small" size={14} />
            {t("shell.secure")}
          </span>
          <nav aria-label={shell("language.label")} className={payStyles.linkLanguages}>
            <ul className={shellStyles.languageList}>
              {locales.map((candidate) => (
                <li key={candidate}>
                  {candidate === locale ? (
                    <span className={`text-label-m ${shellStyles.languageCurrent}`} lang={candidate} aria-current="true">
                      {createTranslator(candidate, "websiteShell")(`language.${candidate}`)}
                    </span>
                  ) : (
                    <a href={linkPathIn(path, candidate)} hrefLang={candidate} lang={candidate} className={`text-label-m ${shellStyles.languageLink}`}>
                      {createTranslator(candidate, "websiteShell")(`language.${candidate}`)}
                    </a>
                  )}
                </li>
              ))}
            </ul>
          </nav>
        </div>
      </header>
      <main id="main-content" tabIndex={-1} className={`page-width ${payStyles.linkMain}`}>
        {children}
      </main>
      <footer className={shellStyles.footer}>
        <div className={`page-width ${shellStyles.footerInner}`}>
          {/* OPEN-QUESTION (call-centre number, decision D3; listed in the P1.D3 pull request): Figma
              41:2 says "Call [call-centre number]". No number is decided, so the footer points to
              the message the link came in. */}
          <p className="text-body-m">{t("shell.questions")}</p>
          {/* Figma 41:16, word for word (every link frame's footer). */}
          <p className="text-body-s">{t("shell.partner")}</p>
        </div>
      </footer>
    </>
  );
}

/**
 * `expiredPending`: the link expired after a request whose answer was lost, so a payment may
 * already be pending. `otherLink`: the page was for another link than the one this browser keeps.
 */
export type LinkProblem = "expired" | "expiredPending" | "invalid" | "missing" | "tooManyRequests" | "error" | "attemptNotFound" | "otherLink";

/** Why the link's checkout cannot be shown (Figma "Link expired" 41:372), and what to do. */
export function LinkProblemView({ locale, problem, retryAfterSeconds = null, reference = null, retryHref }: { locale: Locale; problem: LinkProblem; retryAfterSeconds?: number | null; reference?: string | null; retryHref: string }) {
  const t = createTranslator(locale, "websitePaymentLink");
  const payments = createTranslator(locale, "websitePayments");
  const minutes = retryMinutes(retryAfterSeconds);
  const body = problem === "tooManyRequests" && minutes !== null ? t("problem.tooManyRequests.bodyMinutes", { minutes }) : t(`problem.${problem}.body`);
  const expired = problem === "expired" || problem === "expiredPending";
  const icon = expired ? "clock-large" : "alert-circle-large";
  return (
    <section className={`${ui.card} ${payStyles.state}`} aria-labelledby="link-problem-title">
      <span className={`${payStyles.ring} ${expired ? payStyles.ringNeutral : payStyles.ringWarning}`}>
        <Icon name={icon} size={32} />
      </span>
      <div className={payStyles.stateText} role="status">
        <h1 id="link-problem-title" className="text-title-l">
          {t(`problem.${problem}.title`)}
        </h1>
        <p className="text-body-l">{body}</p>
        {reference !== null && <p className={`text-body-s ${ui.hint}`}>{payments("errors.reference", { reference })}</p>}
      </div>
      {(problem === "tooManyRequests" || problem === "error" || problem === "attemptNotFound" || problem === "otherLink") && (
        <div className={payStyles.stateActions}>
          <a href={retryHref} className={buttonClass("secondary")}>
            {problem === "attemptNotFound" || problem === "otherLink" ? t("problem.backToCheckout") : t("problem.retry")}
          </a>
        </div>
      )}
    </section>
  );
}

/**
 * The link's checkout (Figma "Link opened" 41:2 and "Choose method" 41:61 on one page, so a slow
 * network loads one page, not two): what is owed, the invoice's lines, until when the link works,
 * and the methods.
 */
export function LinkCheckoutView({
  locale,
  data,
  notice,
  method,
  initialKey,
  fingerprint,
  linkChanged = false,
  validUntil,
  initialState,
}: {
  locale: Locale;
  data: PaymentLinkCheckout;
  notice: ReloadNotice | null;
  method: string | null;
  initialKey: string;
  /** The fingerprint of the link's token (token.ts), never the token: the action checks it. */
  fingerprint: string;
  /** The page posted was for another link of this browser: this is the current link's checkout. */
  linkChanged?: boolean;
  /** The link's expiry, in the market's time zone, or null. */
  validUntil: string | null;
  /** Tests only: the pay form's state before the first submission. */
  initialState?: PayFormState;
}) {
  const t = createTranslator(locale, "websitePaymentLink");
  const payments = createTranslator(locale, "websitePayments");
  const { checkout } = data;
  const number = checkout.invoice.number;
  const offered = (code: string | null) => (code !== null && checkout.methods.some((candidate) => candidate.code === code) ? code : null);
  const form =
    checkout.amountToPay === undefined ? null : (
      <PayForm
        locale={locale}
        action={startLinkPayment}
        hidden={{ locale, market: checkout.marketCode, link: fingerprint }}
        groups={payMethodGroups(locale, checkout.methods)}
        amountToPay={checkout.amountToPay}
        initialKey={initialKey}
        defaultMethod={offered(method) ?? offered(checkout.attempts[0]?.method ?? null)}
        defaultPhone=""
        returnTo={linkCheckoutPath(locale)}
        restartHref={linkCheckoutPath(locale)}
        signInAgainOnSessionEnd={false}
        {...(initialState !== undefined ? { initialState } : {})}
      />
    );
  return (
    <>
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{number !== undefined ? payments("checkout.title", { number }) : payments("checkout.titleNoNumber")}</h1>
      </div>
      <p className={`text-body-m ${ui.hint}`}>{t("checkout.intro")}</p>
      {linkChanged && (
        <FocusTarget focusKey="link-changed">
          <Notice tone="warning" title={t("checkout.changed.title")} role="alert">
            <p>{t("checkout.changed.body")}</p>
          </Notice>
        </FocusTarget>
      )}
      <ReloadNoticeView locale={locale} notice={notice} />
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="link-summary-title">
        <h2 id="link-summary-title" className="visually-hidden">
          {payments("checkout.summary")}
        </h2>
        <CheckoutSummary locale={locale} checkout={checkout} due={null} />
        <CheckoutLines locale={locale} checkout={checkout} />
        {validUntil !== null && checkout.state !== "PAID" && <p className={`text-body-s ${ui.hint}`}>{t("checkout.validUntil", { when: validUntil })}</p>}
      </section>
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="link-pay-title">
        <h2 id="link-pay-title" className="visually-hidden">
          {payments("checkout.payTitle")}
        </h2>
        <CheckoutState locale={locale} checkout={checkout} form={form} attemptHref={(attemptId) => linkAttemptPath(locale, attemptId, { link: fingerprint })} paidAction={null} />
      </section>
    </>
  );
}
