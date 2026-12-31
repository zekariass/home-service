import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";
import type { ReactNode } from "react";

import { Icon } from "@/components/Icon";
import type { IconName } from "@/components/icons";
import { ErrorState, PageHeader } from "@/components/states/States";

import type { AdminMarket, GoLiveStatus, InputError, MarketPackFailure, MarketPackItem, VersionStatus } from "./api";
import type { LoadFailure } from "./load";
import styles from "./market-setup.module.css";
import type { ActionOutcome } from "./outcome";

/*
 * Small presentational pieces of the market set-up screens, plain components without hooks, so
 * both server and client components use them and the tests render them to static HTML.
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

/** A market's status: LIVE (success, check) or DRAFT (warning, edit), as in the market list frame. */
export function MarketStatusChip({ locale, status }: { locale: Locale; status: string }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return status === "LIVE" ? (
    <StatusChip tone="success" icon="check-small" label={t("status.market", { status })} />
  ) : (
    <StatusChip tone="warning" icon="edit-warning-small" label={t("status.market", { status })} />
  );
}

const ITEM_TONE: Record<MarketPackItem["status"], Tone> = {
  PASSED: "success",
  RECORDED: "success",
  NOT_APPLICABLE: "neutral",
  FAILED: "danger",
  MISSING: "danger",
};

/** A Market Pack item's status: passed or recorded (success), not applicable (neutral), failed or missing (danger). */
export function ItemStatusChip({ locale, status }: { locale: Locale; status: MarketPackItem["status"] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const tone = ITEM_TONE[status];
  return <StatusChip tone={tone} icon={tone === "success" ? "check-small" : tone === "danger" ? "alert-circle" : undefined} label={t("status.item", { status })} />;
}

/** Whether the system checks the item or staff record it, as the frame's "Automatic" and "Evidence" chips. */
export function ItemKindChip({ locale, kind }: { locale: Locale; kind: MarketPackItem["kind"] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return <StatusChip tone={kind === "AUTOMATIC" ? "brand" : "neutral"} label={t("status.kind", { kind })} />;
}

/** A settings version's status, with "in effect" and "scheduled" for published versions. */
export function VersionStatusChip({
  locale,
  version,
  now,
}: {
  locale: Locale;
  version: { status: VersionStatus; inEffect: boolean; version: number; effectiveFrom?: string };
  now: Date;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const label = (state: string) => t("status.version", { version: version.version, state });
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

const GO_LIVE_TONE: Record<GoLiveStatus, Tone> = { PENDING: "warning", APPROVED: "success", REJECTED: "danger", WITHDRAWN: "neutral" };

export function GoLiveStatusChip({ locale, status }: { locale: Locale; status: GoLiveStatus }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return <StatusChip tone={GO_LIVE_TONE[status]} label={t("status.goLive", { status })} />;
}

const BANNER_TONE = { error: styles.bannerError, illustrative: styles.bannerIllustrative, info: styles.bannerInfo, warning: styles.bannerWarning } as const;
const BANNER_ICON: Record<keyof typeof BANNER_TONE, IconName> = {
  error: "alert-circle-medium",
  illustrative: "sparkles",
  info: "info",
  warning: "alert-circle-medium",
};

/** Banner (Components, node 12:269): an inline message with a title and a body. */
export function Banner({ tone, title, children, role }: { tone: keyof typeof BANNER_TONE; title: string; children?: ReactNode; role?: "alert" | "status" }) {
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

/** A Market Pack item's name, as the checklist frame words it; an item code this console does not know shows as its code. */
export function itemName(locale: Locale, code: string): string {
  return createTranslator(locale, "adminMarketSetup")("item.name", { code });
}

/** A settings section's name; a module section this console does not know shows as its code. */
export function sectionName(locale: Locale, code: string): string {
  return createTranslator(locale, "adminMarketSetup")("section.name", { key: code.replace(/-/g, "_"), code });
}

/** Why an automatic item failed, in words (markets.yaml AdminMarketPackFailure); an unknown code shows as its code. */
export function failureText(locale: Locale, failure: MarketPackFailure): string {
  const t = createTranslator(locale, "adminMarketSetup");
  return t("failure.text", {
    code: failure.code,
    section: failure.section === undefined ? "" : sectionName(locale, failure.section),
    language: failure.language ?? "",
    subject: failure.subject ?? "",
    count: failure.count ?? 0,
  });
}

/** One field problem, from the API (`errors`, with a pointer) or from the console, in words. */
export function fieldErrorText(locale: Locale, error: InputError): string {
  return createTranslator(locale, "adminMarketSetup")("fieldError.message", { code: error.code, pointer: error.pointer });
}

/**
 * The translated message for a refused action (problems.ts kinds), with every field problem, the
 * Market Pack items not done (409 market-pack-incomplete) and the API's correlation ID as the
 * reference to give support. The API's own `title` and `detail` are developer-facing and never shown.
 */
export function ProblemBanner({ locale, outcome }: { locale: Locale; outcome: ActionOutcome }) {
  if (outcome.status !== "failed") return null;
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <Banner tone="error" role="alert" title={t("problem.title", { kind: outcome.kind })}>
      <p>{t("problem.body", { kind: outcome.kind })}</p>
      {outcome.items.length === 0 ? null : (
        <ul className={styles.errorList}>
          {outcome.items.map((item) => (
            <li key={item}>{itemName(locale, item)}</li>
          ))}
        </ul>
      )}
      {outcome.errors.length === 0 ? null : (
        <ul className={styles.errorList}>
          {outcome.errors.map((error, index) => (
            <li key={`${error.pointer}-${index}`}>{fieldErrorText(locale, error)}</li>
          ))}
        </ul>
      )}
      {outcome.kind === "stepUpRequired" ? (
        <p>
          <Link className={styles.link} href="/sign-in">
            {t("stepUp.link")}
          </Link>
        </p>
      ) : null}
      {outcome.correlationId === null ? null : <p className="text-caption">{t("problem.reference", { reference: outcome.correlationId })}</p>}
    </Banner>
  );
}

/** A label and its value, as the rows of the frame's "Market basics" card. */
export function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className={`text-body-m ${styles.factRow}`}>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

export const MARKET_TABS = ["checklist", "settings", "zones", "payments", "translations", "go-live"] as const;
export type MarketTab = (typeof MARKET_TABS)[number];

const TAB_HREF: Record<MarketTab, string> = {
  checklist: "",
  settings: "/settings",
  zones: "/zones",
  payments: "/payments",
  translations: "/translations",
  "go-live": "/go-live",
};

export const marketHref = (code: string, tab: MarketTab = "checklist") => `/market-setup/${code}${TAB_HREF[tab]}`;

/**
 * The head of every page of one market: the way back to the list, the page's title with the
 * market's name, its status, and the market's tabs (checklist, settings, cities and zones,
 * payments, translations, go-live), as the frames' breadcrumb and title row.
 */
export function MarketHeader({
  locale,
  market,
  tab,
  title,
  subtitle,
  actions,
}: {
  locale: Locale;
  market: Pick<AdminMarket, "code" | "name" | "status" | "pendingGoLiveRequestId">;
  tab: MarketTab;
  title: string;
  subtitle?: string;
  actions?: ReactNode;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <>
      <nav aria-label={t("breadcrumb.label")} className={`text-label-m ${styles.breadcrumb}`}>
        <Link href="/market-setup">{t("navigation.label")}</Link>
        <span aria-hidden="true">/</span>
        <span>{t("market.title", { name: market.name, code: market.code })}</span>
      </nav>
      <div className={styles.headerRow}>
        <div className={styles.headerText}>
          <PageHeader title={title} subtitle={subtitle} />
        </div>
        <div className={styles.chips}>
          <MarketStatusChip locale={locale} status={market.status} />
          {market.pendingGoLiveRequestId === undefined ? null : <StatusChip tone="warning" label={t("market.pendingBadge")} />}
          {actions}
        </div>
      </div>
      <nav aria-label={t("tabs.label")} className={`text-label-m ${styles.tabs}`}>
        {MARKET_TABS.map((item) => (
          <Link key={item} href={marketHref(market.code, item)} className={`${styles.tab} ${item === tab ? styles.tabActive : ""}`} aria-current={item === tab ? "page" : undefined}>
            {t("tabs.item", { tab: item.replace(/-/g, "_") })}
          </Link>
        ))}
      </nav>
    </>
  );
}

/** A page that could not load its data: the error state with a retry and the correlation ID. */
export function LoadFailureView({ locale, failure, retryHref, header }: { locale: Locale; failure: LoadFailure; retryHref: string; header?: ReactNode }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const shell = createTranslator(locale, "adminShell");
  return (
    <>
      {header}
      <ErrorState
        title={t("error.title", { status: String(failure.status ?? "none") })}
        body={t("error.body", { status: String(failure.status ?? "none") })}
        retry={{ label: shell("errors.retry"), href: retryHref }}
        reference={failure.correlationId === null ? undefined : shell("errors.reference", { reference: failure.correlationId })}
      />
    </>
  );
}

/** The API base URL is not configured: the shell's configuration error. */
export function Unconfigured({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const shell = createTranslator(locale, "adminShell");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
      <ErrorState title={shell("errors.configTitle")} body={shell("errors.configBody")} />
    </>
  );
}
