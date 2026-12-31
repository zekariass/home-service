import { createTranslator, type Locale } from "@home-service/i18n/admin";
import type { ReactNode } from "react";

import { Icon } from "@/components/Icon";
import type { IconName } from "@/components/icons";

import type { InputError, VersionStatus } from "./api";
import styles from "./catalogue.module.css";
import { formatMoney, type MoneyAmount } from "./money";
import type { ActionOutcome } from "./outcome";

/*
 * Small presentational pieces of the screens, plain components without hooks, so both server and
 * client components use them and the tests render them to static HTML.
 */

export type Tone = "neutral" | "brand" | "success" | "warning" | "danger";

const CHIP_TONE: Record<Tone, string> = {
  neutral: styles.chipNeutral,
  brand: styles.chipBrand,
  success: styles.chipSuccess,
  warning: styles.chipWarning,
  danger: styles.chipDanger,
};

/** Status chip (Components, node 12:188). The text carries the meaning; the icon only repeats it. */
export function StatusChip({ tone, label, icon }: { tone: Tone; label: string; icon?: IconName }) {
  return (
    <span className={`text-label-s ${styles.chip} ${CHIP_TONE[tone]}`}>
      {icon === undefined ? null : <Icon name={icon} size={14} />}
      {label}
    </span>
  );
}

/**
 * A version's status as a chip, with the frame's tones: in effect (success, check), draft
 * (warning, edit), awaiting approval (warning), scheduled (brand), rejected (danger), and
 * superseded, cancelled or discarded (neutral).
 */
export function VersionStatusChip({
  locale,
  version,
  now,
}: {
  locale: Locale;
  version: { status: VersionStatus; inEffect: boolean; version: number; effectiveFrom?: string };
  now: Date;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const label = (state: string) => t("status.chip", { version: version.version, state });
  if (version.status === "PUBLISHED") {
    if (version.inEffect) return <StatusChip tone="success" icon="check-small" label={label("IN_EFFECT")} />;
    const scheduled = version.effectiveFrom !== undefined && Date.parse(version.effectiveFrom) > now.getTime();
    return <StatusChip tone={scheduled ? "brand" : "neutral"} label={label(scheduled ? "SCHEDULED" : "SUPERSEDED")} />;
  }
  switch (version.status) {
    case "DRAFT":
      return <StatusChip tone="warning" icon="edit-warning-small" label={label("DRAFT")} />;
    case "PENDING_APPROVAL":
      return <StatusChip tone="warning" label={label("PENDING_APPROVAL")} />;
    case "REJECTED":
      return <StatusChip tone="danger" icon="alert-circle" label={label("REJECTED")} />;
    default:
      return <StatusChip tone="neutral" label={label(version.status)} />;
  }
}

const BANNER_TONE = { error: styles.bannerError, illustrative: styles.bannerIllustrative, info: styles.bannerInfo, warning: styles.bannerWarning } as const;
const BANNER_ICON: Record<keyof typeof BANNER_TONE, IconName> = {
  error: "alert-circle-medium",
  illustrative: "sparkles",
  info: "info",
  warning: "alert-circle-medium",
};

/** Banner (Components, node 12:269): an inline message with a title and a body. */
export function Banner({
  tone,
  title,
  children,
  role,
}: {
  tone: keyof typeof BANNER_TONE;
  title: string;
  children?: ReactNode;
  role?: "alert" | "status";
}) {
  return (
    <div className={`${styles.banner} ${BANNER_TONE[tone]}`} role={role}>
      <Icon name={BANNER_ICON[tone]} size="md" />
      <div className={styles.bannerText}>
        <p className="text-label-m">{title}</p>
        {children === undefined ? null : <div className={`text-body-s ${styles.secondary}`}>{children}</div>}
      </div>
    </div>
  );
}

/** "ETB 7,200.00", from the API's MoneyAmount string, never as a float. */
export function Money({ locale, value }: { locale: Locale; value: MoneyAmount }) {
  return <span className={styles.numeric}>{formatMoney(locale, value)}</span>;
}

/** One field problem, from the API (`errors`, with a pointer) or from the editor, in words. */
export function fieldErrorText(locale: Locale, error: InputError): string {
  return createTranslator(locale, "adminCatalogue")("fieldError.message", { code: error.code, pointer: error.pointer });
}

/**
 * The translated message for a refused action (problems.ts kinds), with every field problem and
 * the API's correlation ID as the reference to give support. The API's own `title` and `detail`
 * are developer-facing and never shown. Test cases that failed (422 `price-test-cases-failed`)
 * come with their run, which the caller shows with `testRun`.
 */
export function ProblemBanner({ locale, outcome, testRun }: { locale: Locale; outcome: ActionOutcome; testRun?: ReactNode }) {
  if (outcome.status !== "failed") return null;
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <Banner tone="error" role="alert" title={t("problem.title", { kind: outcome.kind })}>
      <p>{t("problem.body", { kind: outcome.kind })}</p>
      {outcome.errors.length === 0 ? null : (
        <ul className={styles.errorList}>
          {outcome.errors.map((error, index) => (
            <li key={`${error.pointer}-${index}`}>{fieldErrorText(locale, error)}</li>
          ))}
        </ul>
      )}
      {outcome.correlationId === null ? null : <p className="text-caption">{t("problem.reference", { reference: outcome.correlationId })}</p>}
      {outcome.testRun === null || testRun === undefined ? null : testRun}
    </Banner>
  );
}

/** A label and its value, as the rows of the frame's "Publish v15" card. */
export function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className={`text-body-m ${styles.factRow}`}>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

/** A label in the staff member's language from labels by language code, else English, else the first. */
export function pickLabel(locale: Locale, labels: Readonly<Record<string, string>> | readonly { language: string; name: string }[]): string {
  if (Array.isArray(labels)) {
    const list = labels as readonly { language: string; name: string }[];
    return (list.find((label) => label.language === locale) ?? list.find((label) => label.language === "en") ?? list[0])?.name ?? "";
  }
  const record = labels as Readonly<Record<string, string>>;
  return record[locale] ?? record.en ?? Object.values(record)[0] ?? "";
}
