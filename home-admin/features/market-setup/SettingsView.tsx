import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { EmptyState, PageHeader } from "@/components/states/States";

import { settingsDecisionBlock, settingsVersionActions, type MarketSetupAbilities, type Viewer } from "./access";
import type { ServerAction } from "./ActionForm";
import type { AdminMarket, SettingsReference, SettingsSection, SettingsVersion, SettingsVersionSummary } from "./api";
import type { SectionState, SettingsState, VersionState } from "./load";
import styles from "./market-setup.module.css";
import { settingsJson } from "./secrets";
import { DecideForms, DraftForm, PublishForm, ReasonForm, SubmitForm, type VersionRef } from "./SettingsForms";
import { formatInstant } from "./time";
import { Banner, Fact, LoadFailureView, MarketHeader, marketHref, sectionName, StatusChip, VersionStatusChip } from "./ui";

export const sectionHref = (code: string, section: string) => `/market-setup/${code}/settings/${section}`;
export const versionHref = (code: string, section: string, versionId: string) => `${sectionHref(code, section)}/${versionId}`;

/**
 * The market's settings sections (the checklist frame's "Set-up by section" and Design §13.4): each
 * section with its owning module, whether go-live needs it, whether a change needs a checker's
 * approval (from the API, Q4), the version in effect, the open draft and what is scheduled.
 */
export function SettingsView({ locale, state, code, now }: { locale: Locale; state: SettingsState; code: string; now: Date }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={marketHref(code, "settings")} header={<PageHeader title={t("settings.title")} />} />;
  }
  const { market, settings } = state;
  return (
    <>
      <MarketHeader locale={locale} market={market} tab="settings" title={t("settings.title")} subtitle={t("settings.subtitle")} />
      <section className={styles.card} aria-labelledby="settings-table-title">
        <h2 id="settings-table-title" className="text-title-s">
          {t("settings.tableTitle")}
        </h2>
        <div className={styles.tableFrame}>
          <table className={styles.table}>
            <caption className="visually-hidden">{t("settings.tableTitle")}</caption>
            <thead>
              <tr className={`text-label-s ${styles.head}`}>
                <th scope="col">{t("settings.column", { column: "section" })}</th>
                <th scope="col">{t("settings.column", { column: "inEffect" })}</th>
                <th scope="col">{t("settings.column", { column: "open" })}</th>
                <th scope="col">{t("settings.column", { column: "scheduled" })}</th>
                <th scope="col">
                  <span className="visually-hidden">{t("settings.column", { column: "link" })}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {settings.sections.map((section) => (
                <tr key={section.section} className={styles.row}>
                  <th scope="row">
                    <span className={`text-label-m ${styles.cellStack}`}>
                      {sectionName(locale, section.section)}
                      <span className={`text-caption ${styles.secondary}`}>{t("settings.owner", { module: section.ownerModule })}</span>
                      <span className={styles.chips}>
                        {section.requiredForGoLive ? <StatusChip tone="brand" label={t("settings.requiredForGoLive")} /> : null}
                        {section.approvalRequired ? <StatusChip tone="neutral" label={t("settings.approvalRequired")} /> : null}
                      </span>
                    </span>
                  </th>
                  <td>{section.inEffect === undefined ? <StatusChip tone="danger" label={t("settings.noneInEffect")} /> : <VersionCell locale={locale} market={market} version={section.inEffect} now={now} />}</td>
                  <td>{section.open === undefined ? <span className={`text-body-s ${styles.secondary}`}>{t("settings.none")}</span> : <VersionCell locale={locale} market={market} version={section.open} now={now} />}</td>
                  <td className="text-body-s">
                    {section.scheduled.length === 0
                      ? t("settings.none")
                      : section.scheduled.map((version) => (
                          <span key={version.versionId} className={styles.cellStack}>
                            {t("settings.scheduledAt", { version: version.version, when: version.effectiveFrom === undefined ? "" : formatInstant(locale, version.effectiveFrom, market.timeZone) })}
                          </span>
                        ))}
                  </td>
                  <td>
                    <Link className={`text-label-m ${styles.link}`} href={sectionHref(market.code, section.section)} aria-label={t("settings.openSection", { section: sectionName(locale, section.section) })}>
                      {t("list.open")}
                    </Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </>
  );
}

function VersionCell({ locale, market, version, now }: { locale: Locale; market: AdminMarket; version: SettingsVersionSummary; now: Date }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <span className={styles.cellStack}>
      <VersionStatusChip locale={locale} version={version} now={now} />
      {version.effectiveFrom === undefined ? null : (
        <span className={`text-caption ${styles.secondary}`}>{t("version.effectiveSince", { when: formatInstant(locale, version.effectiveFrom, market.timeZone) })}</span>
      )}
    </span>
  );
}

/**
 * One settings section: its versions and, for holders of `markets.manage-setup` while no draft is
 * open, a new draft that starts from the content in effect. A module section shows its JSON Schema
 * (`contentSchema`), owned by its module.
 */
export function SectionView({
  locale,
  state,
  abilities,
  save,
  code,
  sectionCode,
  now,
}: {
  locale: Locale;
  state: SectionState;
  abilities: Pick<MarketSetupAbilities, "manageSetup">;
  save: ServerAction;
  code: string;
  sectionCode: string;
  now: Date;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "notFound") {
    return <LoadFailureView locale={locale} failure={{ kind: "failed", status: 404, correlationId: null }} retryHref={marketHref(code, "settings")} header={<PageHeader title={sectionName(locale, sectionCode)} />} />;
  }
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={sectionHref(code, sectionCode)} header={<PageHeader title={sectionName(locale, sectionCode)} />} />;
  }
  const { market, section, versions, inEffect } = state;
  return (
    <>
      <MarketHeader locale={locale} market={market} tab="settings" title={sectionName(locale, section.section)} subtitle={t("settings.owner", { module: section.ownerModule })} />
      <div className={styles.columns}>
        <div className={styles.main}>
          <section className={styles.card} aria-labelledby="section-versions-title">
            <h2 id="section-versions-title" className="text-title-s">
              {t("section.versionsTitle")}
            </h2>
            {versions.length === 0 ? (
              <EmptyState icon="edit" title={t("section.noVersionsTitle")} body={t("section.noVersionsBody")} />
            ) : (
              <ul className={styles.lines}>
                {versions.map((version) => (
                  <li key={version.versionId} className={styles.line}>
                    <span className={styles.cellStack}>
                      <Link className={`text-label-m ${styles.link}`} href={versionHref(market.code, section.section, version.versionId)}>
                        {t("section.versionLink", { version: version.version, ref: version.ref })}
                      </Link>
                      {version.changeSummary === undefined ? null : <span className={`text-body-s ${styles.secondary}`}>{version.changeSummary}</span>}
                    </span>
                    <VersionCell locale={locale} market={market} version={version} now={now} />
                  </li>
                ))}
              </ul>
            )}
          </section>
          {abilities.manageSetup ? (
            <section className={styles.card} aria-labelledby="section-draft-title">
              <h2 id="section-draft-title" className="text-title-s">
                {t("section.newDraftTitle")}
              </h2>
              {section.open === undefined ? (
                <DraftForm locale={locale} market={market.code} section={section.section} version={null} initialContent={inEffect === null ? settingsJson({ section: section.section }) : settingsJson(inEffect.content)} action={save} />
              ) : (
                <p className={`text-body-s ${styles.secondary}`}>
                  {t("section.openExists")}{" "}
                  <Link className={styles.link} href={versionHref(market.code, section.section, section.open.versionId)}>
                    {t("section.versionLink", { version: section.open.version, ref: section.open.ref })}
                  </Link>
                </p>
              )}
            </section>
          ) : null}
        </div>
        <aside className={styles.side}>
          <SectionFacts locale={locale} section={section} />
        </aside>
      </div>
    </>
  );
}

function SectionFacts({ locale, section }: { locale: Locale; section: SettingsSection }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <section className={styles.card} aria-labelledby="section-facts-title">
      <h2 id="section-facts-title" className="text-title-s">
        {t("section.factsTitle")}
      </h2>
      <dl className={styles.facts}>
        <Fact label={t("section.code")}>{section.section}</Fact>
        <Fact label={t("section.ownerModule")}>{section.ownerModule}</Fact>
        <Fact label={t("section.requiredForGoLive")}>{t("common.yesNo", { value: String(section.requiredForGoLive) })}</Fact>
        <Fact label={t("section.approvalRequired")}>{t("common.yesNo", { value: String(section.approvalRequired) })}</Fact>
      </dl>
      {section.contentSchema === undefined ? null : (
        <details className={styles.details}>
          <summary className={`text-label-m ${styles.link}`}>{t("section.schema")}</summary>
          <pre className={`text-caption ${styles.code}`}>{JSON.stringify(section.contentSchema, null, 2)}</pre>
        </details>
      )}
    </section>
  );
}

export interface VersionActionsProps {
  readonly save: ServerAction;
  readonly publish: ServerAction;
  readonly submit: ServerAction;
  readonly decide: ServerAction;
  readonly discard: ServerAction;
  readonly cancel: ServerAction;
}

/**
 * One settings version: its status and history, its content (credentials as secret names only,
 * with present or missing from `references`), and the actions its status and the staff member's
 * permissions allow. A checker never decides a version they made (access.ts settingsDecisionBlock).
 */
export function VersionView({
  locale,
  state,
  abilities,
  viewer,
  actions,
  code,
  sectionCode,
  now,
}: {
  locale: Locale;
  state: VersionState;
  abilities: Pick<MarketSetupAbilities, "manageSetup" | "publishSettings" | "approveSettings">;
  viewer: Viewer;
  actions: VersionActionsProps;
  code: string;
  sectionCode: string;
  now: Date;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "notFound") {
    return <LoadFailureView locale={locale} failure={{ kind: "failed", status: 404, correlationId: null }} retryHref={sectionHref(code, sectionCode)} header={<PageHeader title={sectionName(locale, sectionCode)} />} />;
  }
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={sectionHref(code, sectionCode)} header={<PageHeader title={sectionName(locale, sectionCode)} />} />;
  }
  const { market, section, version } = state;
  const ref: VersionRef = { market: market.code, section: section.section, versionId: version.versionId, lockVersion: version.lockVersion };
  const allowed = settingsVersionActions(version, section.approvalRequired, now);
  const decisionBlock = settingsDecisionBlock(version, viewer);
  return (
    <>
      <MarketHeader
        locale={locale}
        market={market}
        tab="settings"
        title={t("version.title", { section: sectionName(locale, section.section), version: version.version })}
        subtitle={version.ref}
        actions={<VersionStatusChip locale={locale} version={version} now={now} />}
      />
      <div className={styles.columns}>
        <div className={styles.main}>
          {allowed.edit && abilities.manageSetup ? (
            <section className={styles.card} aria-labelledby="version-edit-title">
              <h2 id="version-edit-title" className="text-title-s">
                {t("version.editTitle")}
              </h2>
              <DraftForm locale={locale} market={market.code} section={section.section} version={version} initialContent={settingsJson(version.content)} action={actions.save} />
            </section>
          ) : (
            <section className={styles.card} aria-labelledby="version-content-title">
              <h2 id="version-content-title" className="text-title-s">
                {t("version.contentTitle")}
              </h2>
              <pre className={`text-caption ${styles.code}`}>{settingsJson(version.content)}</pre>
            </section>
          )}
          <References locale={locale} references={version.references} />
        </div>
        <aside className={styles.side}>
          <VersionFacts locale={locale} market={market} version={version} />
          <section className={styles.card} aria-labelledby="version-actions-title">
            <h2 id="version-actions-title" className="text-title-s">
              {t("version.actionsTitle")}
            </h2>
            {allowed.publish && abilities.publishSettings ? <PublishForm locale={locale} version={ref} timeZone={market.timeZone} action={actions.publish} /> : null}
            {allowed.submit && abilities.publishSettings ? (
              <>
                <p className={`text-body-s ${styles.secondary}`}>{t("version.approvalNeeded")}</p>
                <SubmitForm locale={locale} version={ref} timeZone={market.timeZone} action={actions.submit} />
              </>
            ) : null}
            {allowed.discard && abilities.manageSetup ? (
              <ReasonForm locale={locale} version={ref} action={actions.discard} button={t("version.discard")} reasonLabel={t("version.discardReason")} reasonRequired={false} tone="secondary" />
            ) : null}
            {allowed.decide ? (
              decisionBlock === null ? (
                <DecideForms locale={locale} version={ref} action={actions.decide} />
              ) : (
                <p className={`text-body-s ${styles.secondary}`}>{t("version.decisionBlock", { block: decisionBlock })}</p>
              )
            ) : null}
            {allowed.cancel && abilities.publishSettings ? (
              <ReasonForm locale={locale} version={ref} action={actions.cancel} button={t("version.cancel")} reasonLabel={t("version.cancelReason")} reasonRequired tone="danger" />
            ) : null}
            {Object.values(allowed).some(Boolean) ? null : <p className={`text-body-s ${styles.secondary}`}>{t("version.noActions")}</p>}
          </section>
        </aside>
      </div>
    </>
  );
}

function VersionFacts({ locale, market, version }: { locale: Locale; market: AdminMarket; version: SettingsVersion }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const when = (instant: string | undefined) => (instant === undefined ? undefined : formatInstant(locale, instant, market.timeZone));
  const rows: [string, string | undefined][] = [
    [t("version.fact", { fact: "effectiveFrom" }), when(version.effectiveFrom)],
    [t("version.fact", { fact: "requestedEffectiveFrom" }), when(version.requestedEffectiveFrom)],
    [t("version.fact", { fact: "createdBy" }), version.createdBy],
    [t("version.fact", { fact: "createdAt" }), when(version.createdAt)],
    [t("version.fact", { fact: "submittedBy" }), version.submittedBy],
    [t("version.fact", { fact: "submittedAt" }), when(version.submittedAt)],
    [t("version.fact", { fact: "publishedBy" }), version.publishedBy],
    [t("version.fact", { fact: "publishedAt" }), when(version.publishedAt)],
    [t("version.fact", { fact: "changeSummary" }), version.changeSummary],
    [t("version.fact", { fact: "decisionReason" }), version.decisionReason],
  ];
  return (
    <section className={styles.card} aria-labelledby="version-facts-title">
      <h2 id="version-facts-title" className="text-title-s">
        {t("version.factsTitle")}
      </h2>
      <dl className={styles.facts}>
        {rows.map(([label, value]) => (value === undefined ? null : <Fact key={label} label={label}>{value}</Fact>))}
        <Fact label={t("version.fact", { fact: "contentHash" })}>
          <span className={`text-caption ${styles.fingerprint}`}>{version.contentHash}</span>
        </Fact>
      </dl>
    </section>
  );
}

/**
 * The adapters and secrets the content names, each present or missing (`available`). A secret is
 * shown by its name only; the console never reads or shows its value.
 */
export function References({ locale, references }: { locale: Locale; references: readonly SettingsReference[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (references.length === 0) return null;
  const missing = references.filter((reference) => !reference.available).length;
  return (
    <section className={styles.card} aria-labelledby="version-references-title">
      <h2 id="version-references-title" className="text-title-s">
        {t("references.title")}
      </h2>
      {missing === 0 ? null : (
        <Banner tone="warning" title={t("references.missingTitle", { count: missing })}>
          <p>{t("references.missingBody")}</p>
        </Banner>
      )}
      <ul className={styles.lines}>
        {references.map((reference) => (
          <li key={`${reference.pointer}-${reference.name}`} className={styles.line}>
            <span className={styles.cellStack}>
              <span className={`text-label-m ${styles.code}`}>{reference.name}</span>
              <span className={`text-caption ${styles.secondary}`}>{t("references.kind", { kind: reference.kind, pointer: reference.pointer })}</span>
            </span>
            <ReferenceChip locale={locale} available={reference.available} />
          </li>
        ))}
      </ul>
    </section>
  );
}

export function ReferenceChip({ locale, available }: { locale: Locale; available: boolean }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return available ? <StatusChip tone="success" icon="check-small" label={t("references.present")} /> : <StatusChip tone="danger" icon="alert-circle" label={t("references.missing")} />;
}
