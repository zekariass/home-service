import { createTranslator, formatEthiopianDate, wallClockAt, type Locale } from "@home-service/i18n/website";

import { signOut } from "@/app/actions";
import { buttonClass, Chip, Notice, ui, type ChipTone } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { SessionEnded } from "@/features/account/AccountStates";
import type { CustomerProfile, DataRequest } from "@/lib/api/customer";
import { formatPhoneNumber } from "@/lib/market/market";

import { cancelDataRequest } from "./actions";
import { DataRequestForm, PreferencesForm, ProfileForm } from "./SettingsForms";

export type SettingsStatus =
  | "profile-saved"
  | "preferences-saved"
  | "request-created"
  | "request-cancelled"
  | "cannot-cancel"
  | "not-found"
  | "session-ended"
  | "error";

const STATUSES: readonly SettingsStatus[] = ["profile-saved", "preferences-saved", "request-created", "request-cancelled", "cannot-cancel", "not-found", "session-ended", "error"];

export function settingsStatus(value: unknown): SettingsStatus | null {
  return STATUSES.find((status) => status === value) ?? null;
}

/** booking.yaml Reference, the pattern of a data request's reference (for example DR-7K3M-9QXC). */
const REFERENCE = /^[A-Z]{2,4}-[0-9A-Z]{4}-[0-9A-Z]{4}$/;

/** The `reference` query parameter, or null when it is missing or not a reference: it is never shown as given. */
export function settingsReference(value: unknown): string | null {
  return typeof value === "string" && REFERENCE.test(value) ? value : null;
}

function StatusNotice({ locale, status, reference }: { locale: Locale; status: SettingsStatus; reference: string | null }) {
  const t = createTranslator(locale, "websiteAccount");
  const shell = createTranslator(locale, "websiteShell");
  switch (status) {
    case "profile-saved":
      return <Notice tone="success" role="status">{t("profile.saved")}</Notice>;
    case "preferences-saved":
      return <Notice tone="success" role="status">{t("preferences.saved")}</Notice>;
    case "request-created":
      return (
        <Notice tone="success" role="status">
          {t("dataRequests.created", { reference: settingsReference(reference) ?? "" })}
        </Notice>
      );
    case "request-cancelled":
      return <Notice tone="success" role="status">{t("dataRequests.cancelled")}</Notice>;
    case "cannot-cancel":
      return <Notice tone="danger" role="alert">{t("dataRequests.cannotCancel")}</Notice>;
    case "not-found":
      return <Notice tone="danger" role="alert">{t("errors.notFound")}</Notice>;
    case "session-ended":
      return null;
    case "error":
      return <Notice tone="danger" role="alert">{shell("states.errorBody")}</Notice>;
  }
}

const STATUS_TONES: Record<DataRequest["status"], ChipTone> = {
  RECEIVED: "neutral",
  IN_PROGRESS: "brand",
  COMPLETED: "success",
  DECLINED: "danger",
  CANCELLED: "neutral",
};

/** A date in the customer's chosen calendar, in the market's time zone. */
export function displayDate(locale: Locale, instant: string, calendar: CustomerProfile["calendarDisplay"], timeZone: string): string {
  const { date } = wallClockAt(new Date(instant), timeZone);
  if (calendar === "ETHIOPIAN") return formatEthiopianDate(locale, date);
  return new Intl.DateTimeFormat(locale, { dateStyle: "long", timeZone: "UTC" }).format(new Date(`${date}T00:00:00Z`));
}

/** Figma "20 Profile" (33:4480), in the website's account layout. */
export function SettingsView({
  locale,
  profile,
  languages,
  timeZone,
  dataRequests,
  status,
  reference,
  idempotencyKey,
}: {
  locale: Locale;
  profile: CustomerProfile;
  languages: readonly { code: string; name: string }[];
  timeZone: string;
  dataRequests: readonly DataRequest[] | null;
  status: SettingsStatus | null;
  reference: string | null;
  idempotencyKey: string;
}) {
  const t = createTranslator(locale, "websiteAccount");
  const signIn = createTranslator(locale, "websiteSignIn");
  const shell = createTranslator(locale, "websiteShell");
  if (status === "session-ended") return <SessionEnded locale={locale} returnTo={`/${locale}/account/settings`} />;
  return (
    <>
      <h1 className="text-title-l">{t("settings.title")}</h1>
      {status !== null && <StatusNotice locale={locale} status={status} reference={reference} />}
      <section className={ui.card}>
        <ProfileForm
          locale={locale}
          profile={{
            firstName: profile.firstName ?? "",
            lastName: profile.lastName ?? "",
            email: profile.email ?? "",
            phone: formatPhoneNumber(profile.phoneNumber, profile.marketCode),
            lockVersion: profile.lockVersion,
          }}
        />
      </section>
      <section className={ui.card}>
        <PreferencesForm
          locale={locale}
          preferences={{
            language: profile.language,
            calendarDisplay: profile.calendarDisplay,
            showLocalTime: profile.showLocalTime,
            lockVersion: profile.lockVersion,
            languages,
          }}
        />
      </section>
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="data-requests-title">
        <h2 id="data-requests-title" className="text-title-m">
          {t("dataRequests.title")}
        </h2>
        <p className="text-body-m">{t("dataRequests.lead")}</p>
        {dataRequests === null ? (
          <Notice tone="danger" role="alert">
            {shell("states.errorBody")}
          </Notice>
        ) : dataRequests.length === 0 ? (
          <p className={`text-body-m ${styles.secondary}`}>{t("dataRequests.empty")}</p>
        ) : (
          <ul className={styles.list} aria-label={t("dataRequests.listLabel")}>
            {dataRequests.map((request) => (
              <li key={request.id} className={`${ui.card} ${styles.cardBody}`}>
                <div className={styles.cardHead}>
                  <h3 className="text-title-s">{t("dataRequests.kind", { kind: request.kind })}</h3>
                  <Chip tone={STATUS_TONES[request.status]} icon={request.status === "COMPLETED" ? "check" : "clock"}>
                    {t("dataRequests.status", { status: request.status })}
                  </Chip>
                </div>
                <p className={`text-body-s ${styles.secondary}`}>
                  {t("dataRequests.summary", { reference: request.reference, date: displayDate(locale, request.createdAt, profile.calendarDisplay, timeZone) })}
                </p>
                {request.messageToCustomer !== undefined && <p className="text-body-m">{request.messageToCustomer}</p>}
                {request.status === "RECEIVED" && (
                  <form action={cancelDataRequest}>
                    <input type="hidden" name="locale" value={locale} />
                    <input type="hidden" name="dataRequestId" value={request.id} />
                    <input type="hidden" name="lockVersion" value={request.lockVersion} />
                    <button type="submit" className={buttonClass("tertiary")}>
                      {t("dataRequests.cancel")}
                    </button>
                  </form>
                )}
              </li>
            ))}
          </ul>
        )}
        <DataRequestForm locale={locale} idempotencyKey={idempotencyKey} />
      </section>
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="sign-out-title">
        <h2 id="sign-out-title" className="text-title-m">
          {t("signOut.title")}
        </h2>
        <p className="text-body-m">{t("signOut.body")}</p>
        <form action={signOut}>
          <input type="hidden" name="locale" value={locale} />
          <button type="submit" className={buttonClass("secondary")}>
            {signIn("signOut")}
          </button>
        </form>
      </section>
    </>
  );
}
