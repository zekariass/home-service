import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { PageHeader } from "@/components/states/States";

import type { ServerAction } from "./ActionForm";
import { decisionBlock, type Viewer } from "./access";
import styles from "./catalogue.module.css";
import type { PriceBookVersionState } from "./load";
import { ComparisonTable, RulesTable } from "./PriceBookTables";
import { Breadcrumb } from "./ServiceView";
import { LoadFailure, serviceName } from "./ServicesView";
import { TestRunSummary, TestRunView } from "./TestRunView";
import { formatInstant } from "./time";
import { Banner, Fact, VersionStatusChip } from "./ui";
import { DecisionForm, RunAgainButton } from "./VersionActions";

/**
 * The checker's page for a price book version awaiting approval (pricing.yaml
 * decideAdminPriceBookVersion): the submission (requested time, note, submitter's request), the
 * test run made for this page with the price changes it shows, and the difference from the version
 * it supersedes. The decision sends back the submission and the run this page showed
 * (`reviewedSubmission`, `reviewedTestRun`), so a change in between is refused with 409 and shown.
 * A maker of the version, or a staff member without the approve permission, sees the page but not
 * the decision (Payouts batch approval frame: "Maker and checker must be different people").
 */
export function ReviewView({
  locale,
  state,
  viewer,
  timeZone,
  marketCode,
  now,
  decide,
  serviceCode,
  versionId,
}: {
  locale: Locale;
  state: PriceBookVersionState;
  viewer: Viewer;
  timeZone: string;
  marketCode: string;
  now: Date;
  decide: ServerAction;
  serviceCode: string;
  versionId: string;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const shell = createTranslator(locale, "adminShell");
  if (state.kind === "failed") {
    return (
      <LoadFailure
        locale={locale}
        failure={state}
        retryHref={`/catalogue/${serviceCode}/price-book/${versionId}/review`}
        header={
          <>
            <Breadcrumb locale={locale} />
            <PageHeader title={t("review.titleUnknown")} />
          </>
        }
      />
    );
  }
  const { service, version, run, compareWith } = state;
  const block = decisionBlock(version, viewer);
  const tested = run !== null && !("kind" in run) ? run : null;
  return (
    <>
      <Breadcrumb locale={locale} service={service} current={t("review.crumb", { version: version.version })} />
      <div className={styles.headerRow}>
        <div className={styles.headerText}>
          <PageHeader title={t("review.title", { service: serviceName(locale, service), version: version.version })} subtitle={t("review.subtitle")} />
        </div>
        <div className={styles.chips}>
          <VersionStatusChip locale={locale} version={version} now={now} />
        </div>
      </div>
      <div className={styles.columns}>
        <div className={styles.main}>
          <section className={styles.main} aria-labelledby="review-run-title">
            <div className={styles.sectionHead}>
              <h2 id="review-run-title" className={`text-title-s ${styles.sectionTitle}`}>
                {t("testRun.title")}
              </h2>
              <RunAgainButton locale={locale} />
            </div>
            {tested === null ? (
              <Banner tone="error" role="alert" title={t("testRun.failedTitle")}>
                <p>{t("review.noRunBody")}</p>
                {run !== null && "kind" in run && run.correlationId !== null ? (
                  <p className="text-caption">{shell("errors.reference", { reference: run.correlationId })}</p>
                ) : null}
              </Banner>
            ) : (
              <>
                <p className={`text-body-m ${styles.secondary}`}>
                  <TestRunSummary locale={locale} run={tested} />
                  {tested.supersedes === undefined ? null : ` · ${t("testRun.supersedes", { version: tested.supersedes.version })}`}
                </p>
                {tested.passed ? null : (
                  <Banner tone="warning" title={t("review.changesTitle")}>
                    {t("review.changesBody")}
                  </Banner>
                )}
                <TestRunView locale={locale} run={tested} />
              </>
            )}
          </section>
          {compareWith === null ? (
            <section className={styles.main} aria-labelledby="review-rules-title">
              <h2 id="review-rules-title" className={`text-title-s ${styles.sectionTitle}`}>
                {t("review.firstVersion")}
              </h2>
              <RulesTable locale={locale} content={version.content} />
            </section>
          ) : (
            <section className={styles.main} aria-labelledby="review-compare-title">
              <h2 id="review-compare-title" className={`text-title-s ${styles.sectionTitle}`}>
                {t("compare.title", { before: compareWith.version, after: version.version })}
              </h2>
              <ComparisonTable locale={locale} before={compareWith.content} after={version.content} beforeVersion={compareWith.version} afterVersion={version.version} />
            </section>
          )}
        </div>
        <aside className={styles.side}>
          <div className={styles.card}>
            <h2 className="text-title-s">{t("review.submission")}</h2>
            <dl className={styles.facts}>
              <Fact label={t("facts.requestedEffectiveFrom")}>
                {version.requestedEffectiveFrom === undefined ? t("review.atApproval") : formatInstant(locale, version.requestedEffectiveFrom, timeZone)}
              </Fact>
              {version.approval === undefined ? null : <Fact label={t("review.requestedAt")}>{formatInstant(locale, version.approval.requestedAt, timeZone)}</Fact>}
              {version.approval === undefined ? null : <Fact label={t("review.summary")}>{version.approval.summary}</Fact>}
              {version.changeSummary === undefined ? null : <Fact label={t("facts.changeSummary")}>{version.changeSummary}</Fact>}
              <Fact label={t("facts.form")}>{version.formVersion === undefined ? t("facts.noForm") : t("services.formVersion", { version: version.formVersion.version })}</Fact>
              <Fact label={t("submit.effectOnOffers")}>{t("submit.effectOnOffersValue")}</Fact>
              <Fact label={t("facts.contentHash")}>
                <span className={`text-body-s ${styles.code}`}>{version.contentHash.slice(0, 12)}</span>
              </Fact>
            </dl>
          </div>
          <div className={styles.card}>
            <h2 className="text-title-s">{t("decision.title")}</h2>
            {block === "notPending" || version.submissionId === undefined ? (
              <p className={`text-body-m ${styles.secondary}`}>{t("decision.blocked", { reason: "notPending" })}</p>
            ) : (
              <DecisionForm
                locale={locale}
                serviceCode={service.code}
                versionId={version.versionId}
                market={marketCode}
                reviewedSubmission={version.submissionId}
                reviewedTestRun={tested?.fingerprint ?? null}
                action={decide}
                blocked={block === null ? null : t("decision.blocked", { reason: block })}
              />
            )}
            <p className={`text-body-s ${styles.secondary}`}>{t("decision.makerChecker")}</p>
          </div>
          <Link href={`/catalogue/${service.code}/price-book/${version.versionId}`} className={styles.link}>
            {t("review.backToVersion", { version: version.version })}
          </Link>
        </aside>
      </div>
    </>
  );
}
