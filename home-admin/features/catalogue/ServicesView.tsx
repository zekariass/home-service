import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";
import type { ReactNode } from "react";

import { EmptyState, ErrorState, PageHeader, SkeletonBar } from "@/components/states/States";

import type { AdminServiceSummary } from "./api";
import styles from "./catalogue.module.css";
import type { Failure, ServicesState } from "./load";
import { pickLabel, StatusChip } from "./ui";

/** The API is not configured, or no market is selected: the screens cannot load anything. */
export function ContextProblem({ locale, kind, title }: { locale: Locale; kind: "unconfigured" | "noMarket"; title: string }) {
  const shell = createTranslator(locale, "adminShell");
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <>
      <PageHeader title={title} />
      {kind === "unconfigured" ? (
        <ErrorState title={shell("errors.configTitle")} body={shell("errors.configBody")} />
      ) : (
        <ErrorState title={t("context.noMarketTitle")} body={t("context.noMarketBody")} />
      )}
    </>
  );
}

/** A page whose data could not be loaded: the States page's error state, with a retry and the reference. */
export function LoadFailure({ locale, failure, retryHref, header }: { locale: Locale; failure: Failure; retryHref: string; header: ReactNode }) {
  const shell = createTranslator(locale, "adminShell");
  const t = createTranslator(locale, "adminCatalogue");
  const kind = failure.status === 404 ? "notFound" : failure.status === 403 ? "forbidden" : "other";
  return (
    <>
      {header}
      <ErrorState
        title={t("loadError.title", { kind })}
        body={t("loadError.body", { kind })}
        retry={kind === "other" ? { label: shell("errors.retry"), href: retryHref } : undefined}
        reference={failure.correlationId === null ? undefined : shell("errors.reference", { reference: failure.correlationId })}
      />
    </>
  );
}

export function serviceName(locale: Locale, service: Pick<AdminServiceSummary, "texts" | "code">): string {
  return pickLabel(locale, service.texts) || service.code;
}

/**
 * The list of the market's services (catalogue.yaml listAdminCatalogueServices), each with the form
 * version in effect, in the admin table layout. A service opens its form and price book versions.
 */
export function ServicesView({ locale, marketName, state }: { locale: Locale; marketName: string; state: ServicesState }) {
  const t = createTranslator(locale, "adminCatalogue");
  const header = <PageHeader title={t("services.title", { market: marketName })} subtitle={t("services.subtitle")} />;
  if (state.kind === "failed") return <LoadFailure locale={locale} failure={state} retryHref="/catalogue" header={header} />;
  if (state.services.length === 0) {
    return (
      <>
        {header}
        <EmptyState icon="globe-active" title={t("services.emptyTitle")} body={t("services.emptyBody")} action={{ label: t("services.refresh"), href: "/catalogue" }} />
      </>
    );
  }
  return (
    <>
      {header}
      <div className={styles.tableFrame}>
        <table className={styles.table}>
          <caption className="visually-hidden">{t("services.caption")}</caption>
          <thead>
            <tr className={`text-label-m ${styles.head}`}>
              <th scope="col">{t("services.column.service")}</th>
              <th scope="col">{t("services.column.category")}</th>
              <th scope="col">{t("services.column.status")}</th>
              <th scope="col">{t("services.column.form")}</th>
            </tr>
          </thead>
          <tbody>
            {state.services.map((service) => (
              <tr key={service.code} className={styles.row}>
                <th scope="row">
                  <div className={styles.cellStack}>
                    <Link href={`/catalogue/${service.code}`} className={`text-label-l ${styles.link}`}>
                      {serviceName(locale, service)}
                    </Link>
                    <span className={`text-body-s ${styles.code}`}>{service.code}</span>
                  </div>
                </th>
                <td className="text-body-m">{service.categoryCode}</td>
                <td>
                  <span className={styles.chips}>
                    <StatusChip tone={service.active ? "brand" : "neutral"} label={t("services.active", { active: String(service.active) })} />
                    {service.illustrative ? <StatusChip tone="neutral" label={t("services.illustrative")} /> : null}
                  </span>
                </td>
                <td className="text-body-m">
                  {service.formInEffect === undefined ? (
                    <span className={styles.secondary}>{t("services.noForm")}</span>
                  ) : (
                    t("services.formVersion", { version: service.formInEffect.version })
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

/** The services list while it loads: skeleton rows in the table's layout (States page). */
export function CatalogueLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
      <div className={styles.tableFrame} role="status" aria-label={t("loading.label")}>
        <div className={styles.skeletonBlock}>
          <SkeletonBar width="30%" />
          {[0, 1, 2].map((row) => (
            <div key={row} className={styles.subRows}>
              <SkeletonBar width="45%" height="md" />
              <SkeletonBar width="25%" />
            </div>
          ))}
        </div>
      </div>
    </>
  );
}
