import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { PageHeader } from "@/components/states/States";

import type { CatalogueAbilities } from "./access";
import type { AdminService, FormVersionSummary, PriceBookVersionSummary } from "./api";
import styles from "./catalogue.module.css";
import type { Failure, ServiceState } from "./load";
import { LoadFailure, serviceName } from "./ServicesView";
import { formatInstant } from "./time";
import { Banner, pickLabel, StatusChip, VersionStatusChip } from "./ui";

export function Breadcrumb({ locale, service, current }: { locale: Locale; service?: Pick<AdminService, "code" | "texts">; current?: string }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <nav aria-label={t("breadcrumb.label")} className={`text-body-s ${styles.breadcrumb}`}>
      <Link href="/catalogue">{t("navigation.label")}</Link>
      {service === undefined ? null : (
        <>
          <span aria-hidden="true">/</span>
          <Link href={`/catalogue/${service.code}`}>{serviceName(locale, service)}</Link>
        </>
      )}
      {current === undefined ? null : (
        <>
          <span aria-hidden="true">/</span>
          <span aria-current="page">{current}</span>
        </>
      )}
    </nav>
  );
}

type VersionRow = (FormVersionSummary | PriceBookVersionSummary) & { readonly requestedEffectiveFrom?: string };

function VersionsTable({
  locale,
  caption,
  versions,
  hrefOf,
  timeZone,
  now,
}: {
  locale: Locale;
  caption: string;
  versions: readonly VersionRow[];
  hrefOf: (versionId: string) => string;
  timeZone: string;
  now: Date;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  // Newest first: the open version and the one in effect are what staff look for.
  const rows = [...versions].sort((a, b) => b.version - a.version);
  return (
    <div className={styles.tableFrame}>
      <table className={styles.table}>
        <caption className="visually-hidden">{caption}</caption>
        <thead>
          <tr className={`text-label-m ${styles.head}`}>
            <th scope="col">{t("versions.column.version")}</th>
            <th scope="col">{t("versions.column.status")}</th>
            <th scope="col">{t("versions.column.effective")}</th>
            <th scope="col">{t("versions.column.summary")}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((version) => (
            <tr key={version.versionId} className={styles.row}>
              <th scope="row">
                <Link href={hrefOf(version.versionId)} className={`text-label-l ${styles.link}`}>
                  {t("versions.number", { version: version.version })}
                </Link>
              </th>
              <td>
                <VersionStatusChip locale={locale} version={version} now={now} />
              </td>
              <td className="text-body-m">
                {version.effectiveFrom !== undefined
                  ? formatInstant(locale, version.effectiveFrom, timeZone)
                  : version.requestedEffectiveFrom !== undefined
                    ? t("versions.requested", { time: formatInstant(locale, version.requestedEffectiveFrom, timeZone) })
                    : <span className={styles.secondary}>{t("versions.notScheduled")}</span>}
              </td>
              <td className="text-body-m">{version.changeSummary ?? <span className={styles.secondary}>{t("versions.noSummary")}</span>}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function SectionError({ locale, failure }: { locale: Locale; failure: Failure }) {
  const t = createTranslator(locale, "adminCatalogue");
  const shell = createTranslator(locale, "adminShell");
  return (
    <Banner tone="error" role="alert" title={t("versions.loadError")}>
      {failure.correlationId === null ? null : <p className="text-caption">{shell("errors.reference", { reference: failure.correlationId })}</p>}
    </Banner>
  );
}

const isOpen = (version: { status: string }) => version.status === "DRAFT" || version.status === "PENDING_APPROVAL";

/**
 * A service's page: its variants, its customer form's versions and its price book's versions, each
 * with its status (catalogue.yaml getAdminCatalogueService, listAdminServiceFormVersions;
 * pricing.yaml listAdminPriceBookVersions). A new draft is offered to staff who may manage it when
 * no version is open (each has at most one: 409 `config-version-conflict` otherwise).
 */
export function ServiceView({
  locale,
  state,
  abilities,
  timeZone,
  now,
  serviceCode,
}: {
  locale: Locale;
  state: ServiceState;
  abilities: CatalogueAbilities;
  timeZone: string;
  now: Date;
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
            <PageHeader title={serviceCode} />
          </>
        }
      />
    );
  }
  const { service } = state;
  const forms = state.formVersions;
  const books = state.priceBookVersions;
  return (
    <>
      <Breadcrumb locale={locale} service={service} />
      <div className={styles.headerRow}>
        <div className={styles.headerText}>
          <PageHeader title={serviceName(locale, service)} subtitle={t("service.subtitle", { code: service.code, category: service.categoryCode })} />
        </div>
        <div className={styles.chips}>
          <StatusChip tone={service.active ? "brand" : "neutral"} label={t("services.active", { active: String(service.active) })} />
          {service.illustrative ? <StatusChip tone="neutral" label={t("services.illustrative")} /> : null}
        </div>
      </div>

      <section className={styles.main} aria-labelledby="variants-title">
        <h2 id="variants-title" className={`text-title-s ${styles.sectionTitle}`}>
          {t("service.variants")}
        </h2>
        <div className={styles.tableFrame}>
          <table className={styles.table}>
            <caption className="visually-hidden">{t("service.variants")}</caption>
            <tbody>
              {service.variants.map((variant) => (
                <tr key={variant.code} className={styles.row}>
                  <th scope="row" className="text-label-l">
                    {pickLabel(locale, variant.texts) || variant.code}
                  </th>
                  <td className={`text-body-s ${styles.code}`}>{variant.code}</td>
                  <td>
                    <StatusChip tone={variant.active ? "brand" : "neutral"} label={t("services.active", { active: String(variant.active) })} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      <section className={styles.main} aria-labelledby="forms-title">
        <div className={styles.sectionHead}>
          <h2 id="forms-title" className={`text-title-s ${styles.sectionTitle}`}>
            {t("service.forms")}
          </h2>
          {abilities.manageForms && Array.isArray(forms) && !forms.some(isOpen) ? (
            <Link href={`/catalogue/${service.code}/form/new`} className={`text-label-m ${styles.buttonSecondary} ${styles.small}`}>
              {t("service.newFormDraft")}
            </Link>
          ) : null}
        </div>
        {!Array.isArray(forms) ? (
          <SectionError locale={locale} failure={forms as Failure} />
        ) : forms.length === 0 ? (
          <p className={`text-body-m ${styles.secondary}`}>{t("service.noForms")}</p>
        ) : (
          <VersionsTable
            locale={locale}
            caption={t("service.forms")}
            versions={forms}
            hrefOf={(id) => `/catalogue/${service.code}/form/${id}`}
            timeZone={timeZone}
            now={now}
          />
        )}
      </section>

      {books === null ? null : (
        <section className={styles.main} aria-labelledby="books-title">
          <div className={styles.sectionHead}>
            <h2 id="books-title" className={`text-title-s ${styles.sectionTitle}`}>
              {t("service.priceBook")}
            </h2>
            {abilities.managePriceBooks && Array.isArray(books) && !books.some(isOpen) ? (
              <Link href={`/catalogue/${service.code}/price-book/new`} className={`text-label-m ${styles.buttonSecondary} ${styles.small}`}>
                {t("service.newPriceBookDraft")}
              </Link>
            ) : null}
          </div>
          {!Array.isArray(books) ? (
            <SectionError locale={locale} failure={books as Failure} />
          ) : books.length === 0 ? (
            <p className={`text-body-m ${styles.secondary}`}>{t("service.noPriceBook")}</p>
          ) : (
            <VersionsTable
              locale={locale}
              caption={t("service.priceBook")}
              versions={books}
              hrefOf={(id) => `/catalogue/${service.code}/price-book/${id}`}
              timeZone={timeZone}
              now={now}
            />
          )}
        </section>
      )}
      {service.illustrative ? (
        <Banner tone="illustrative" title={t("illustrative.title")}>
          {t("illustrative.body")}
        </Banner>
      ) : null}
    </>
  );
}
