import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { PageHeader } from "@/components/states/States";

import type { ServerAction } from "./ActionForm";
import type { CatalogueAbilities } from "./access";
import type { FormDefinition, FormVersion } from "./api";
import styles from "./catalogue.module.css";
import type { FormVersionState } from "./load";
import { Breadcrumb } from "./ServiceView";
import { LoadFailure, serviceName } from "./ServicesView";
import { formatInstant } from "./time";
import { Banner, Fact, VersionStatusChip } from "./ui";
import { DiscardForm, FormDefinitionEditor, PublishFormForm } from "./VersionActions";

export interface FormActions {
  readonly save: ServerAction;
  readonly publish: ServerAction;
  readonly discard: ServerAction;
}

/** The questions of a definition as a table: what is asked, how, and which pricing dimension it sets. */
export function QuestionsTable({ locale, definition }: { locale: Locale; definition: FormDefinition }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <div className={styles.tableFrame}>
      <table className={styles.table}>
        <caption className="visually-hidden">{t("questions.caption")}</caption>
        <thead>
          <tr className={`text-label-m ${styles.head}`}>
            <th scope="col">{t("questions.column.question")}</th>
            <th scope="col">{t("questions.column.type")}</th>
            <th scope="col">{t("questions.column.dimension")}</th>
            <th scope="col">{t("questions.column.sensitivity")}</th>
          </tr>
        </thead>
        <tbody>
          {definition.questions.map((question) => (
            <tr key={question.id} className={styles.row}>
              <th scope="row">
                <div className={styles.cellStack}>
                  <span className={`text-label-l ${styles.code}`}>{question.id}</span>
                  <span className={`text-body-s ${styles.secondary}`}>{t("questions.required", { required: String(question.required) })}</span>
                </div>
              </th>
              <td className="text-body-m">{t("questions.type", { type: question.type })}</td>
              <td className={`text-body-m ${styles.code}`}>{question.dimension ?? t("questions.noDimension")}</td>
              <td className="text-body-m">{t("questions.sensitivity", { sensitivity: question.sensitivity ?? "normal" })}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function FormFacts({ locale, version, timeZone }: { locale: Locale; version: FormVersion; timeZone: string }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <dl className={styles.facts}>
      <Fact label={t("facts.status")}>{t("status.label", { status: version.status })}</Fact>
      {version.effectiveFrom === undefined ? null : <Fact label={t("facts.effectiveFrom")}>{formatInstant(locale, version.effectiveFrom, timeZone)}</Fact>}
      <Fact label={t("questions.count")}>{t("questions.countValue", { count: version.definition.questions.length })}</Fact>
      {version.changeSummary === undefined ? null : <Fact label={t("facts.changeSummary")}>{version.changeSummary}</Fact>}
      <Fact label={t("facts.updatedAt")}>{formatInstant(locale, version.updatedAt, timeZone)}</Fact>
      <Fact label={t("facts.contentHash")}>
        <span className={`text-body-s ${styles.code}`}>{version.contentHash.slice(0, 12)}</span>
      </Fact>
    </dl>
  );
}

/** Q6: publishing a form needs no checker, yet a changed dimension can change prices. */
function PricesCaveat({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <Banner tone="warning" title={t("publishForm.caveatTitle")}>
      {t("publishForm.caveatBody")}
    </Banner>
  );
}

/**
 * A service form version (catalogue.yaml getAdminServiceFormVersion), or a new draft started from
 * the form in effect (createAdminServiceFormDraft). A draft is edited as its definition's JSON and
 * published by a staff member with `catalogue.publish-forms`, now or from a later time.
 */
export function FormVersionView({
  locale,
  state,
  abilities,
  timeZone,
  marketCode,
  now,
  actions,
  serviceCode,
  isNew,
}: {
  locale: Locale;
  state: FormVersionState;
  abilities: CatalogueAbilities;
  timeZone: string;
  marketCode: string;
  now: Date;
  actions: FormActions;
  serviceCode: string;
  /** The new-draft page: `state.version` is then the form in effect to start from, if any. */
  isNew: boolean;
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
            <PageHeader title={t("form.titleUnknown")} />
          </>
        }
      />
    );
  }
  const { service, version, versions } = state;
  const title = <PageHeader title={t("form.title", { service: serviceName(locale, service) })} subtitle={t("form.subtitle")} />;

  if (isNew) {
    const open = versions.find((item) => item.status === "DRAFT");
    const crumb = <Breadcrumb locale={locale} service={service} current={t("form.newCrumb")} />;
    if (open !== undefined) {
      return (
        <>
          {crumb}
          {title}
          <Banner tone="warning" title={t("form.openTitle")}>
            <p>{t("form.openBody", { version: open.version })}</p>
            <Link href={`/catalogue/${service.code}/form/${open.versionId}`} className={styles.link}>
              {t("form.openLink", { version: open.version })}
            </Link>
          </Banner>
        </>
      );
    }
    return (
      <>
        {crumb}
        {title}
        <div className={styles.columns}>
          <div className={styles.main}>
            <FormDefinitionEditor
              locale={locale}
              serviceCode={service.code}
              versionId={null}
              lockVersion={null}
              market={marketCode}
              definition={version === null ? "" : JSON.stringify(version.definition, null, 2)}
              changeSummary=""
              action={actions.save}
              readOnly={false}
            />
          </div>
          <aside className={styles.side}>
            <div className={styles.card}>
              <h2 className="text-title-s">{t("form.newTitle")}</h2>
              <p className={`text-body-m ${styles.secondary}`}>{version === null ? t("form.newFromBlank") : t("form.newFrom", { version: version.version })}</p>
            </div>
          </aside>
        </div>
      </>
    );
  }

  if (version === null) return null;
  const editable = version.status === "DRAFT" && abilities.manageForms;
  const ref = { serviceCode: version.serviceCode, versionId: version.versionId, lockVersion: version.lockVersion, market: marketCode };
  return (
    <>
      <Breadcrumb locale={locale} service={service} current={t("form.crumb", { version: version.version })} />
      <div className={styles.headerRow}>
        <div className={styles.headerText}>{title}</div>
        <div className={styles.chips}>
          <VersionStatusChip locale={locale} version={version} now={now} />
        </div>
      </div>
      <div className={styles.columns}>
        <div className={styles.main}>
          <section className={styles.main} aria-labelledby="questions-title">
            <h2 id="questions-title" className={`text-title-s ${styles.sectionTitle}`}>
              {t("questions.title")}
            </h2>
            <QuestionsTable locale={locale} definition={version.definition} />
          </section>
          <section className={styles.main} aria-labelledby="definition-title">
            <h2 id="definition-title" className={`text-title-s ${styles.sectionTitle}`}>
              {t("formEditor.title")}
            </h2>
            <FormDefinitionEditor
              locale={locale}
              serviceCode={version.serviceCode}
              versionId={version.versionId}
              lockVersion={version.lockVersion}
              market={marketCode}
              definition={JSON.stringify(version.definition, null, 2)}
              changeSummary={version.changeSummary ?? ""}
              action={actions.save}
              readOnly={!editable}
            />
          </section>
        </div>
        <aside className={styles.side}>
          <div className={styles.card}>
            <h2 className="text-title-s">{t("form.crumb", { version: version.version })}</h2>
            <FormFacts locale={locale} version={version} timeZone={timeZone} />
          </div>
          {version.status === "DRAFT" && abilities.publishForms ? (
            <div className={styles.card}>
              <h2 className="text-title-s">{t("publishForm.title", { version: version.version })}</h2>
              <PricesCaveat locale={locale} />
              <PublishFormForm locale={locale} version={ref} timeZone={timeZone} action={actions.publish} />
            </div>
          ) : null}
          {editable ? (
            <details className={`${styles.card} ${styles.details}`}>
              <summary className="text-label-m">{t("discard.title")}</summary>
              <DiscardForm locale={locale} version={ref} action={actions.discard} />
            </details>
          ) : null}
        </aside>
      </div>
    </>
  );
}
