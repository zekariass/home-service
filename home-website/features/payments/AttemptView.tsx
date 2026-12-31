import { createTranslator, type Locale } from "@home-service/i18n/website";

import { Icon } from "@/components/ui/Icon";
import { Chip, Notice, buttonClass, ui } from "@/components/ui/ui";
import type { PaymentAttemptProgress } from "@/lib/api/billing";
import { formatMoney } from "@/lib/format/money";

import { attemptScreen, countdown, isFinal, maskedPhoneEnding, safeCheckoutUrl, SCREEN_CHIP, type AttemptScreen } from "./model";
import styles from "./Payments.module.css";
import { Countdown, StatusPoller } from "./StatusPoller";

/** Where the waiting screen's buttons go; null leaves the button out. */
export interface AttemptLinks {
  /** This page, read again ("Check status again"), with automatic updates as they are. */
  readonly self: string;
  /** This page with automatic updates off, and on again. */
  readonly autoOff: string;
  readonly autoOn: string;
  /** The checkout with the same method chosen: "I didn't get the prompt" (resend). */
  readonly resend: string | null;
  /** The checkout: change of method, and "Try again" after a failure. */
  readonly checkout: string | null;
  /** Where the invoice or the receipts are, for the final screens. */
  readonly done: { readonly href: string; readonly label: string } | null;
}

const RING: Record<AttemptScreen, string> = {
  approve: "",
  takingLonger: styles.ringWarning!,
  redirect: "",
  starting: "",
  confirming: "",
  paid: styles.ringSuccess!,
  failed: styles.ringDanger!,
  expired: styles.ringNeutral!,
  cancelled: styles.ringNeutral!,
  duplicate: styles.ringWarning!,
  refunded: styles.ringNeutral!,
  disputed: styles.ringWarning!,
  reversed: styles.ringDanger!,
};

function texts(locale: Locale, screen: AttemptScreen, progress: PaymentAttemptProgress, method: string, when: string | null): { readonly title: string; readonly body: string } {
  const t = createTranslator(locale, "websitePayments");
  const { attempt } = progress;
  const amount = formatMoney(locale, attempt.amount);
  switch (screen) {
    case "approve": {
      const digits = maskedPhoneEnding(attempt.phoneNumberMasked);
      return { title: t("attempt.approve.title"), body: digits === null ? t("attempt.approve.body", { method }) : t("attempt.approve.bodyPhone", { method, digits }) };
    }
    case "takingLonger":
      // OPEN-QUESTION (refund timing; listed in the P1.W1c pull request): Figma 41:198 says when money
      // that left the account comes back if the payment fails. Neither the design nor the contract
      // sets that time, so the screen does not say it.
      return { title: t("attempt.takingLonger.title"), body: t("attempt.takingLonger.body", { method }) };
    case "redirect":
      return { title: t("attempt.redirect.title"), body: t("attempt.redirect.body", { method }) };
    case "starting":
      return { title: t("attempt.starting.title"), body: t("attempt.starting.body") };
    case "confirming":
      return { title: t("attempt.confirming.title"), body: t("attempt.confirming.body") };
    case "paid":
      if (attempt.status !== "SUCCEEDED") return { title: t("attempt.alreadyPaid.title"), body: t("attempt.alreadyPaid.body") };
      return { title: t("attempt.paid.title"), body: when === null ? t("attempt.paid.body", { amount, method }) : t("attempt.paid.bodyWhen", { amount, method, when }) };
    case "failed":
      return { title: t("attempt.failed.title"), body: `${t(`attempt.failed.${attempt.failureReason ?? "OTHER"}`)} ${t("attempt.failed.retry")}` };
    case "expired":
      return { title: t("attempt.expired.title"), body: t("attempt.expired.body") };
    case "cancelled":
      return { title: t("attempt.cancelled.title"), body: t("attempt.cancelled.body") };
    case "duplicate":
      return { title: t("attempt.duplicate.title"), body: t("attempt.duplicate.body") };
    case "refunded":
      return { title: attempt.status === "PARTIALLY_REFUNDED" ? t("attempt.partlyRefunded.title") : t("attempt.refunded.title"), body: t("attempt.refunded.body") };
    case "disputed":
      return { title: t("attempt.disputed.title"), body: t("attempt.disputed.body") };
    case "reversed":
      return { title: t("attempt.reversed.title"), body: t("attempt.reversed.body") };
  }
}

function RingContent({ locale, screen, secondsLeft, auto }: { locale: Locale; screen: AttemptScreen; secondsLeft: number | null; auto: boolean }) {
  const t = createTranslator(locale, "websitePayments");
  switch (screen) {
    case "approve":
      return (
        <>
          <Icon name="phone-large" size={28} />
          {secondsLeft !== null && <Countdown key={secondsLeft} secondsLeft={secondsLeft} label={t("attempt.approve.timer")} refreshAtEnd={auto} className={`text-title-s ${styles.time}`} />}
        </>
      );
    case "takingLonger":
      return (
        <span className="text-title-l" aria-hidden="true">
          …
        </span>
      );
    case "paid":
      return <Icon name="check" size={32} />;
    case "failed":
    case "duplicate":
    case "disputed":
    case "reversed":
      return <Icon name="alert-circle-large" size={32} />;
    case "redirect":
      return <Icon name="lock" size={32} />;
    case "refunded":
      return <Icon name="refresh-small" size={32} />;
    default:
      return <Icon name="clock-large" size={32} />;
  }
}

/** A `<meta http-equiv="refresh">` for browsers without JavaScript, inside <noscript>. */
function NoScriptRefresh({ seconds }: { seconds: number }) {
  const value = Math.max(2, Math.min(Math.round(seconds), 60));
  return <noscript dangerouslySetInnerHTML={{ __html: `<meta http-equiv="refresh" content="${value}">` }} />;
}

/**
 * One payment attempt's screen (Design §10.5; Figma "Approve on phone" 41:132, "Pending" 41:198,
 * "Paid" 41:272, "Failed" 41:326, "Checkout / Payment states" 38:1112). Shared by the signed-in
 * attempt page (P1.W1c) and the payment-link attempt page (P1.D3).
 *
 * The title and text sit in a polite live region, so a screen reader announces a new state when
 * the poller reads the page again. While the attempt is not final the page polls every
 * `pollAfterSeconds` (StatusPoller; <noscript> meta refresh without JavaScript), unless the customer
 * switched automatic updates off (`auto` false).
 */
export function AttemptView({
  locale,
  progress,
  methodName,
  now,
  auto,
  links,
  when,
  heading = "h1",
}: {
  locale: Locale;
  progress: PaymentAttemptProgress;
  methodName: string;
  now: number;
  auto: boolean;
  links: AttemptLinks;
  /** When the payment was confirmed, in the customer's calendar and time zone, or null. */
  when: string | null;
  heading?: "h1" | "h2";
}) {
  const t = createTranslator(locale, "websitePayments");
  const { attempt } = progress;
  const screen = attemptScreen(progress, now);
  const chip = SCREEN_CHIP[screen];
  const left = screen === "approve" ? countdown(attempt.customerActionExpiresAt, now) : null;
  const secondsLeft = left === null ? null : left.minutes * 60 + left.seconds;
  const { title, body } = texts(locale, screen, progress, methodName, when);
  const polling = !isFinal(attempt.status) && progress.pollAfterSeconds !== undefined ? progress.pollAfterSeconds : null;
  const gatewayUrl = screen === "redirect" ? safeCheckoutUrl(attempt.checkoutUrl) : null;
  const Heading = heading;
  const tryAgain = (screen === "failed" || screen === "expired" || screen === "cancelled") && links.checkout !== null;
  const waiting = screen === "approve" || screen === "takingLonger" || screen === "redirect" || screen === "starting" || screen === "confirming";
  return (
    <>
      <section className={`${ui.card} ${styles.state}`} aria-labelledby="attempt-title">
        <span className={`${styles.ring} ${RING[screen]}`}>
          <RingContent locale={locale} screen={screen} secondsLeft={secondsLeft} auto={auto} />
        </span>
        <div className={styles.stateText} role="status" aria-live="polite" aria-atomic="true">
          <Heading id="attempt-title" className="text-title-l">
            {title}
          </Heading>
          <p className="text-body-l">{body}</p>
        </div>
        <Chip tone={chip.tone} icon={chip.icon}>
          {t(`chip.${chip.label}`)}
        </Chip>
        <p className={`text-body-m ${ui.hint}`}>{t("attempt.line", { amount: formatMoney(locale, attempt.amount), method: methodName })}</p>
        <div className={styles.stateActions}>
          {gatewayUrl !== null && (
            <a href={gatewayUrl} rel="noreferrer" className={buttonClass("primary")}>
              {t("attempt.redirect.continue")}
            </a>
          )}
          {tryAgain && (
            <a href={links.checkout!} className={buttonClass("primary")}>
              {t("attempt.tryAgain")}
            </a>
          )}
          {screen === "approve" && links.resend !== null && (
            <a href={links.resend} className={buttonClass("secondary")}>
              {t("attempt.approve.noPrompt")}
            </a>
          )}
          {polling !== null && (
            <a href={links.self} className={buttonClass(screen === "approve" ? "tertiary" : "secondary")}>
              {t("attempt.checkAgain")}
            </a>
          )}
          {(screen === "approve" || screen === "redirect") && links.checkout !== null && (
            <a href={links.checkout} className={buttonClass("tertiary")}>
              {t("attempt.changeMethod")}
            </a>
          )}
          {!waiting && links.done !== null && (
            <a href={links.done.href} className={buttonClass(tryAgain ? "tertiary" : "secondary")}>
              {links.done.label}
            </a>
          )}
        </div>
        <p className={`text-body-s ${styles.secure}`}>
          <Icon name="lock-small" size={14} />
          {t("attempt.secure")}
        </p>
      </section>

      {(screen === "approve" || screen === "takingLonger" || screen === "confirming" || screen === "starting") && (
        <Notice tone="info" title={t("attempt.keepOpenTitle")}>
          <p>{t("attempt.keepOpen", { method: methodName })}</p>
        </Notice>
      )}

      {polling !== null && auto && (
        <>
          <StatusPoller seconds={polling} />
          <NoScriptRefresh seconds={polling} />
        </>
      )}
      {polling !== null && (
        <p className={`text-body-s ${ui.hint}`}>
          {auto ? (
            <>
              {t("attempt.autoNote")}{" "}
              <a href={links.autoOff} className={styles.actionLink}>
                {t("attempt.autoOff")}
              </a>
            </>
          ) : (
            <>
              {t("attempt.autoOffNote")}{" "}
              <a href={links.autoOn} className={styles.actionLink}>
                {t("attempt.autoOn")}
              </a>
            </>
          )}
        </p>
      )}
    </>
  );
}

/** How long the waiting screen waits before reading the attempt again after a failed read. */
export function retryReadSeconds(retryAfterSeconds: number | null): number {
  return Math.max(5, Math.min(retryAfterSeconds ?? 10, 60));
}

/**
 * The waiting screen when reading the attempt failed for a moment (no answer, a 5xx, 429): the
 * payment itself is not affected, so the page keeps waiting and reads it again (the poller, the
 * <noscript> refresh, "Check status again") instead of replacing the screen with an error and
 * stopping the updates. Only the correlation reference of the failure is shown.
 */
export function AttemptUncheckedView({
  locale,
  auto,
  links,
  retryAfterSeconds,
  reference,
  heading = "h1",
}: {
  locale: Locale;
  auto: boolean;
  links: Pick<AttemptLinks, "self" | "autoOff" | "autoOn">;
  retryAfterSeconds: number | null;
  reference: string | null;
  heading?: "h1" | "h2";
}) {
  const t = createTranslator(locale, "websitePayments");
  const seconds = retryReadSeconds(retryAfterSeconds);
  const Heading = heading;
  return (
    <>
      <section className={`${ui.card} ${styles.state}`} aria-labelledby="attempt-title">
        <span className={`${styles.ring} ${styles.ringNeutral}`}>
          <Icon name="clock-large" size={24} />
        </span>
        <div className={styles.stateText} role="status" aria-live="polite" aria-atomic="true">
          <Heading id="attempt-title" className="text-title-l">
            {t("attempt.unchecked.title")}
          </Heading>
          <p className="text-body-l">{t("attempt.unchecked.body")}</p>
          {reference !== null && <p className={`text-body-s ${ui.hint}`}>{t("errors.reference", { reference })}</p>}
        </div>
        <div className={styles.stateActions}>
          <a href={links.self} className={buttonClass("secondary")}>
            {t("attempt.checkAgain")}
          </a>
        </div>
      </section>
      {auto && (
        <>
          <StatusPoller seconds={seconds} />
          <NoScriptRefresh seconds={seconds} />
        </>
      )}
      <p className={`text-body-s ${ui.hint}`}>
        {auto ? (
          <>
            {t("attempt.autoNote")}{" "}
            <a href={links.autoOff} className={styles.actionLink}>
              {t("attempt.autoOff")}
            </a>
          </>
        ) : (
          <>
            {t("attempt.autoOffNote")}{" "}
            <a href={links.autoOn} className={styles.actionLink}>
              {t("attempt.autoOn")}
            </a>
          </>
        )}
      </p>
    </>
  );
}
