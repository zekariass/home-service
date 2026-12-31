import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";
import type { ReactNode } from "react";

import { PageHeader, SkeletonBar } from "@/components/states/States";

import type { ServerAction } from "./ActionForm";
import { decisionBlock, priceBookActions, type CatalogueAbilities, type Viewer } from "./access";
import type { AdminService, PriceBookVersion, PriceTestRun } from "./api";
import styles from "./catalogue.module.css";
import { DraftWorkspace } from "./DraftWorkspace";
import type { Failure, NewPriceBookState, PriceBookVersionState } from "./load";
import { blankDraft, modelFromContent } from "./price-book-model";
import { ComparisonTable, RulesTable, TestCasesTable } from "./PriceBookTables";
import { Breadcrumb } from "./ServiceView";
import { LoadFailure, serviceName } from "./ServicesView";
import { ownResults, TestRunSummary, TestRunView } from "./TestRunView";
import { formatInstant } from "./time";
import { Banner, Fact, VersionStatusChip } from "./ui";
import { CancelForm, DiscardForm, RunAgainButton, SubmitForm, WithdrawForm } from "./VersionActions";

export interface PriceBookActions {
  readonly save: ServerAction;
  readonly submit: ServerAction;
  readonly withdraw: ServerAction;
  readonly discard: ServerAction;
  readonly cancel: ServerAction;
}

interface Market {
  /** The market the page is rendered for; every form sends it back (actions.ts refuses another). */
  readonly code: string;
  readonly name: string;
  readonly timeZone: string;
}

const activeVariants = (service: AdminService) => service.variants.filter((variant) => variant.active).map((variant) => variant.code);

function Header({ locale, service, version, inEffect, now }: { locale: Locale; service: AdminService; version: PriceBookVersion | null; inEffect: PriceBookVersion["version"] | null; now: Date }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <>
      <Breadcrumb locale={locale} service={service} current={version === null ? t("priceBook.newCrumb") : t("versions.number", { version: version.version })} />
      <div className={styles.headerRow}>
        <div className={styles.headerText}>
          <PageHeader title={t("priceBook.title", { service: serviceName(locale, service) })} subtitle={t("priceBook.subtitle")} />
        </div>
        <div className={styles.chips}>
          {inEffect === null || inEffect === version?.version ? null : (
            <VersionStatusChip locale={locale} version={{ status: "PUBLISHED", inEffect: true, version: inEffect }} now={now} />
          )}
          {version === null ? null : <VersionStatusChip locale={locale} version={version} now={now} />}
        </div>
      </div>
    </>
  );
}

/** The test run section: the results table and a way to run them again, or why they could not run. */
function TestRunSection({ locale, run }: { locale: Locale; run: PriceTestRun | Failure | null }) {
  const t = createTranslator(locale, "adminCatalogue");
  const shell = createTranslator(locale, "adminShell");
  if (run === null) return null;
  return (
    <section className={styles.main} aria-labelledby="test-run-title">
      <div className={styles.sectionHead}>
        <h2 id="test-run-title" className={`text-title-s ${styles.sectionTitle}`}>
          {t("testRun.title")}
        </h2>
        <RunAgainButton locale={locale} />
      </div>
      {"kind" in run ? (
        <Banner tone="error" role="alert" title={t("testRun.failedTitle")}>
          <p>{t("testRun.failedBody")}</p>
          {run.correlationId === null ? null : <p className="text-caption">{shell("errors.reference", { reference: run.correlationId })}</p>}
        </Banner>
      ) : (
        <>
          <p className={`text-body-m ${styles.secondary}`}>
            <TestRunSummary locale={locale} run={run} />
            {run.supersedes === undefined ? null : ` · ${t("testRun.supersedes", { version: run.supersedes.version })}`}
          </p>
          <TestRunView locale={locale} run={run} />
        </>
      )}
    </section>
  );
}

function Comparison({ locale, compareWith, version }: { locale: Locale; compareWith: PriceBookVersion | null; version: PriceBookVersion }) {
  const t = createTranslator(locale, "adminCatalogue");
  if (compareWith === null) return null;
  return (
    <section className={styles.main} aria-labelledby="compare-title">
      <h2 id="compare-title" className={`text-title-s ${styles.sectionTitle}`}>
        {t("compare.title", { before: compareWith.version, after: version.version })}
      </h2>
      <ComparisonTable locale={locale} before={compareWith.content} after={version.content} beforeVersion={compareWith.version} afterVersion={version.version} />
    </section>
  );
}

function Illustrative({ locale, service }: { locale: Locale; service: AdminService }) {
  const t = createTranslator(locale, "adminCatalogue");
  return service.illustrative ? (
    <Banner tone="illustrative" title={t("illustrative.title")}>
      {t("illustrative.body")}
    </Banner>
  ) : null;
}

/** The facts every version's side card starts with. */
function VersionFacts({ locale, version, market }: { locale: Locale; version: PriceBookVersion; market: Market }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <dl className={styles.facts}>
      <Fact label={t("facts.status")}>{t("status.label", { status: version.status })}</Fact>
      {version.effectiveFrom === undefined ? null : <Fact label={t("facts.effectiveFrom")}>{formatInstant(locale, version.effectiveFrom, market.timeZone)}</Fact>}
      {version.requestedEffectiveFrom === undefined ? null : (
        <Fact label={t("facts.requestedEffectiveFrom")}>{formatInstant(locale, version.requestedEffectiveFrom, market.timeZone)}</Fact>
      )}
      <Fact label={t("facts.form")}>{version.formVersion === undefined ? t("facts.noForm") : t("services.formVersion", { version: version.formVersion.version })}</Fact>
      {version.changeSummary === undefined ? null : <Fact label={t("facts.changeSummary")}>{version.changeSummary}</Fact>}
      <Fact label={t("facts.updatedAt")}>{formatInstant(locale, version.updatedAt, market.timeZone)}</Fact>
      <Fact label={t("facts.contentHash")}>
        <span className={`text-body-s ${styles.code}`}>{version.contentHash.slice(0, 12)}</span>
      </Fact>
    </dl>
  );
}

/** The frame's "Publish v15" card, for a draft: test cases, effective time, approver, effect on offers. */
function SubmitCard({
  locale,
  version,
  run,
  market,
  actions,
  canManage,
}: {
  locale: Locale;
  version: PriceBookVersion;
  run: PriceTestRun | Failure | null;
  market: Market;
  actions: PriceBookActions;
  canManage: boolean;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const tested = run !== null && !("kind" in run) ? run : null;
  const own = tested === null ? null : ownResults(tested);
  const ownFailing = own !== null && own.passed < own.total;
  const ref = { serviceCode: version.serviceCode, versionId: version.versionId, lockVersion: version.lockVersion, market: market.code };
  return (
    <>
      <div className={styles.card}>
        <h2 className="text-title-s">{t("submit.title", { version: version.version })}</h2>
        <dl className={styles.facts}>
          <Fact label={t("submit.testCases")}>{own === null ? t("submit.notRun") : t("testRun.summary", { passed: own.passed, total: own.total })}</Fact>
          <Fact label={t("submit.approver")}>{t("submit.approverValue")}</Fact>
          <Fact label={t("submit.effectOnOffers")}>{t("submit.effectOnOffersValue")}</Fact>
          <Fact label={t("facts.form")}>{version.formVersion === undefined ? t("facts.noForm") : t("services.formVersion", { version: version.formVersion.version })}</Fact>
        </dl>
        {ownFailing ? (
          <Banner tone="error" title={t("submit.blockedTitle")}>
            {t("submit.blockedBody", {
              cases: tested!.results.filter((result) => result.definedIn.version === version.version && result.outcome !== "PASSED").map((result) => result.name).join(", "),
            })}
          </Banner>
        ) : null}
        {canManage ? (
          <SubmitForm locale={locale} version={ref} timeZone={market.timeZone} action={actions.submit} blocked={ownFailing ? t("submit.blockedTitle") : null} />
        ) : (
          <p className={`text-body-s ${styles.secondary}`}>{t("permission.manageNeeded")}</p>
        )}
      </div>
      {canManage ? (
        <details className={`${styles.card} ${styles.details}`}>
          <summary className="text-label-m">{t("discard.title")}</summary>
          <DiscardForm locale={locale} version={ref} action={actions.discard} />
        </details>
      ) : null}
    </>
  );
}

function StatusCard({
  locale,
  version,
  market,
  actions,
  abilities,
  viewer,
  now,
}: {
  locale: Locale;
  version: PriceBookVersion;
  market: Market;
  actions: PriceBookActions;
  abilities: CatalogueAbilities;
  viewer: Viewer;
  now: Date;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const allowed = priceBookActions(version, now);
  const ref = { serviceCode: version.serviceCode, versionId: version.versionId, lockVersion: version.lockVersion, market: market.code };
  const block = decisionBlock(version, viewer);
  return (
    <div className={styles.card}>
      <h2 className="text-title-s">{t("versions.number", { version: version.version })}</h2>
      <VersionFacts locale={locale} version={version} market={market} />
      {allowed.review ? (
        block === null ? (
          <Link href={`/catalogue/${version.serviceCode}/price-book/${version.versionId}/review`} className={`text-label-l ${styles.button} ${styles.wide}`}>
            {t("review.open")}
          </Link>
        ) : (
          <p className={`text-body-s ${styles.secondary}`}>{t("decision.blocked", { reason: block })}</p>
        )
      ) : null}
      {allowed.withdraw && abilities.managePriceBooks ? (
        <details className={styles.details}>
          <summary className="text-label-m">{t("withdraw.title")}</summary>
          <WithdrawForm locale={locale} version={ref} action={actions.withdraw} />
        </details>
      ) : null}
      {allowed.cancel && abilities.managePriceBooks ? (
        <details className={styles.details}>
          <summary className="text-label-m">{t("cancel.title")}</summary>
          <p className={`text-body-s ${styles.secondary}`}>{t("cancel.body")}</p>
          <CancelForm locale={locale} version={ref} action={actions.cancel} />
        </details>
      ) : null}
    </div>
  );
}

/**
 * One price book version (pricing.yaml getAdminPriceBookVersion). A draft opens in the editor with
 * its test run and the card to send it for approval (or to discard it); any other status shows its
 * content read-only with what its status allows: withdraw or review (awaiting approval), cancel
 * (scheduled). The run (runAdminPriceTestCases) is made for this page: it changes nothing.
 */
export function PriceBookVersionView({
  locale,
  state,
  abilities,
  viewer,
  market,
  now,
  actions,
  serviceCode,
}: {
  locale: Locale;
  state: PriceBookVersionState;
  abilities: CatalogueAbilities;
  viewer: Viewer;
  market: Market;
  now: Date;
  actions: PriceBookActions;
  serviceCode: string;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  if (state.kind === "failed") {
    return (
      <LoadFailure
        locale={locale}
        failure={state}
        retryHref={`/catalogue/${serviceCode}`}
        header={
          <>
            <Breadcrumb locale={locale} />
            <PageHeader title={t("priceBook.titleUnknown")} />
          </>
        }
      />
    );
  }
  const { service, version, run, compareWith } = state;
  const inEffect = state.versions.find((item) => item.inEffect)?.version ?? null;
  const header = <Header locale={locale} service={service} version={version} inEffect={inEffect} now={now} />;
  const before: ReactNode = (
    <>
      <Comparison locale={locale} compareWith={compareWith} version={version} />
      <TestRunSection locale={locale} run={run} />
    </>
  );

  if (version.status === "DRAFT" && abilities.managePriceBooks) {
    return (
      <>
        {header}
        <DraftWorkspace
          locale={locale}
          serviceCode={service.code}
          versionId={version.versionId}
          lockVersion={version.lockVersion}
          market={market.code}
          saved={version.content}
          initial={modelFromContent(version.content)}
          savedSummary={version.changeSummary ?? ""}
          serviceVariants={activeVariants(service)}
          saveAction={actions.save}
          before={before}
          side={
            <>
              <SubmitCard locale={locale} version={version} run={run} market={market} actions={actions} canManage />
              <Illustrative locale={locale} service={service} />
            </>
          }
        />
      </>
    );
  }

  return (
    <>
      {header}
      <div className={styles.columns}>
        <div className={styles.main}>
          {before}
          <section className={styles.main} aria-labelledby="rules-title">
            <h2 id="rules-title" className={`text-title-s ${styles.sectionTitle}`}>
              {t("rules.title")}
            </h2>
            <RulesTable locale={locale} content={version.content} />
          </section>
          <section className={styles.main} aria-labelledby="cases-title">
            <h2 id="cases-title" className={`text-title-s ${styles.sectionTitle}`}>
              {t("testCases.title")}
            </h2>
            <TestCasesTable locale={locale} content={version.content} />
          </section>
        </div>
        <aside className={styles.side}>
          {version.status === "DRAFT" ? (
            <SubmitCard locale={locale} version={version} run={run} market={market} actions={actions} canManage={false} />
          ) : (
            <StatusCard locale={locale} version={version} market={market} actions={actions} abilities={abilities} viewer={viewer} now={now} />
          )}
          <Illustrative locale={locale} service={service} />
        </aside>
      </div>
    </>
  );
}

/**
 * A new price book draft (createAdminPriceBookDraft), starting from the version in effect (or the
 * latest published one), or, for a service without a price book, from its currency and active
 * variants with one empty ROUNDING rule: nothing is filled in for the maker.
 */
export function NewPriceBookView({
  locale,
  state,
  currency,
  marketCode,
  now,
  actions,
  serviceCode,
}: {
  locale: Locale;
  state: NewPriceBookState;
  currency: string;
  marketCode: string;
  now: Date;
  actions: Pick<PriceBookActions, "save">;
  serviceCode: string;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  if (state.kind === "failed") {
    return (
      <LoadFailure
        locale={locale}
        failure={state}
        retryHref={`/catalogue/${serviceCode}/price-book/new`}
        header={
          <>
            <Breadcrumb locale={locale} />
            <PageHeader title={t("priceBook.titleUnknown")} />
          </>
        }
      />
    );
  }
  const { service, startFrom } = state;
  const open = state.versions.find((item) => item.status === "DRAFT" || item.status === "PENDING_APPROVAL");
  const inEffect = state.versions.find((item) => item.inEffect)?.version ?? null;
  const header = <Header locale={locale} service={service} version={null} inEffect={inEffect} now={now} />;
  if (open !== undefined) {
    return (
      <>
        {header}
        <Banner tone="warning" title={t("priceBook.openTitle")}>
          <p>{t("priceBook.openBody", { version: open.version })}</p>
          <Link href={`/catalogue/${service.code}/price-book/${open.versionId}`} className={styles.link}>
            {t("priceBook.openLink", { version: open.version })}
          </Link>
        </Banner>
      </>
    );
  }
  return (
    <>
      {header}
      <DraftWorkspace
        locale={locale}
        serviceCode={service.code}
        versionId={null}
        lockVersion={null}
        market={marketCode}
        saved={null}
        initial={startFrom === null ? blankDraft(currency, activeVariants(service)) : modelFromContent(startFrom.content)}
        savedSummary=""
        serviceVariants={activeVariants(service)}
        saveAction={actions.save}
        side={
          <>
            <div className={styles.card}>
              <h2 className="text-title-s">{t("priceBook.newTitle")}</h2>
              <p className={`text-body-m ${styles.secondary}`}>
                {startFrom === null ? t("priceBook.newFromBlank") : t("priceBook.newFrom", { version: startFrom.version })}
              </p>
            </div>
            <Illustrative locale={locale} service={service} />
          </>
        }
      />
    </>
  );
}

/** A version page while it loads: skeletons in the two-column layout (States page). */
export function PriceBookLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <div className={styles.columns} role="status" aria-label={t("loading.label")}>
      <div className={styles.main}>
        <SkeletonBar width="40%" height="md" />
        <div className={styles.tableFrame}>
          <div className={styles.skeletonBlock}>
            {[0, 1, 2, 3].map((row) => (
              <SkeletonBar key={row} width={`${80 - row * 10}%`} />
            ))}
          </div>
        </div>
      </div>
      <div className={styles.side}>
        <div className={styles.card}>
          <SkeletonBar width="50%" height="md" />
          <SkeletonBar width="90%" />
          <SkeletonBar width="70%" />
        </div>
      </div>
    </div>
  );
}
