import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";
import type { ReactNode } from "react";

import { EmptyState, ErrorState, PageHeader, SkeletonBar } from "@/components/states/States";
import { formatInstant } from "@/features/catalogue/time";

import type { AdminRequestSummary } from "./api";
import { QUEUE_TABS, type Failure, type QueueParams, type QueueState, type QueueTab } from "./load";
import styles from "./requests.module.css";
import { slaState } from "./sla";
import { SlaTimer } from "./SlaTimer";
import { RequestStatusChip } from "./ui";

/** The API is not configured, or no market is selected: the screens cannot load anything. */
export function ContextProblem({ locale, kind }: { locale: Locale; kind: "unconfigured" | "noMarket" }) {
  const shell = createTranslator(locale, "adminShell");
  const t = createTranslator(locale, "adminRequests");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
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
  const t = createTranslator(locale, "adminRequests");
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

function tabHref(tab: QueueTab): string {
  return tab === "open" ? "/requests" : `/requests?tab=${tab}`;
}

function nextHref(params: QueueParams, cursor: string): string {
  const query = new URLSearchParams();
  if (params.tab !== "open") query.set("tab", params.tab);
  query.set("cursor", cursor);
  return `/requests?${query.toString()}`;
}

/**
 * The request queue (booking.yaml listAdminRequests), after "Admin / Work queues / 1440": the
 * market's open requests in the API's order (soonest SLA first, then oldest), with each one's SLA
 * timer and status. A breached row is highlighted and its chip says "breached" in words. A
 * reference typed in the search box finds that request in any status.
 */
export function QueueView({
  locale,
  marketName,
  timeZone,
  params,
  state,
  renderedAt,
}: {
  locale: Locale;
  marketName: string;
  timeZone: string;
  params: QueueParams;
  state: QueueState;
  /** The server's clock when the page was rendered, the timers' starting point. */
  renderedAt: number;
}) {
  const t = createTranslator(locale, "adminRequests");
  const header = (
    <>
      <PageHeader title={t("queue.title", { market: marketName })} subtitle={t("queue.subtitle")} />
      <nav aria-label={t("queue.tabsLabel")}>
        <ul className={styles.tabs}>
          {QUEUE_TABS.map((tab) => {
            const active = params.reference === null && params.invalidReference === null && tab === params.tab;
            return (
              <li key={tab}>
                <Link href={tabHref(tab)} className={`text-label-m ${styles.tab} ${active ? styles.tabActive : ""}`} aria-current={active ? "page" : undefined}>
                  {t("queue.tab", { tab })}
                </Link>
              </li>
            );
          })}
        </ul>
      </nav>
      <form method="get" action="/requests" className={styles.search} role="search" aria-label={t("queue.searchLabel")}>
        <div className={styles.field}>
          <label htmlFor="queue-reference" className="text-label-m">
            {t("queue.reference")}
          </label>
          <input
            id="queue-reference"
            name="reference"
            type="search"
            defaultValue={params.reference ?? params.invalidReference ?? ""}
            className={`text-body-m ${styles.input}`}
            aria-invalid={params.invalidReference !== null ? true : undefined}
            aria-describedby={params.invalidReference !== null ? "queue-reference-error" : "queue-reference-hint"}
            autoComplete="off"
          />
          <p id="queue-reference-hint" className={`text-body-s ${styles.secondary}`}>
            {t("queue.referenceHint")}
          </p>
          {params.invalidReference !== null ? (
            <p id="queue-reference-error" className={`text-body-s ${styles.fieldError}`}>
              {t("queue.referenceInvalid")}
            </p>
          ) : null}
        </div>
        <button type="submit" className={`text-label-l ${styles.buttonSecondary}`}>
          {t("queue.find")}
        </button>
        {params.reference !== null || params.invalidReference !== null ? (
          <Link href="/requests" className={`text-label-l ${styles.buttonText}`}>
            {t("queue.clear")}
          </Link>
        ) : null}
      </form>
    </>
  );
  if (state.kind === "failed") return <LoadFailure locale={locale} failure={state} retryHref={params.tab === "open" ? "/requests" : tabHref(params.tab)} header={header} />;
  if (state.items.length === 0) {
    return (
      <>
        {header}
        <EmptyState
          icon="chat-active"
          title={params.reference !== null || params.invalidReference !== null ? t("queue.notFoundTitle") : t("queue.emptyTitle")}
          body={params.reference !== null || params.invalidReference !== null ? t("queue.notFoundBody") : t("queue.emptyBody")}
          action={{ label: t("queue.refresh"), href: "/requests" }}
        />
      </>
    );
  }
  return (
    <>
      {header}
      <div className={styles.tableFrame}>
        <table className={styles.table}>
          <caption className="visually-hidden">{t("queue.caption")}</caption>
          <thead>
            <tr className={`text-label-s ${styles.head}`}>
              <th scope="col">{t("queue.column.reference")}</th>
              <th scope="col">{t("queue.column.service")}</th>
              <th scope="col">{t("queue.column.source")}</th>
              <th scope="col">{t("queue.column.submitted")}</th>
              <th scope="col">{t("queue.column.sla")}</th>
              <th scope="col">{t("queue.column.status")}</th>
            </tr>
          </thead>
          <tbody>
            {state.items.map((item) => (
              <QueueRow key={item.id} locale={locale} item={item} timeZone={timeZone} renderedAt={renderedAt} />
            ))}
          </tbody>
        </table>
      </div>
      {state.nextCursor === null ? null : (
        <div>
          <Link href={nextHref(params, state.nextCursor)} className={`text-label-l ${styles.buttonSecondary}`}>
            {t("queue.next")}
          </Link>
        </div>
      )}
      <p className={`text-body-s ${styles.secondary}`}>{t("queue.note")}</p>
    </>
  );
}

function QueueRow({ locale, item, timeZone, renderedAt }: { locale: Locale; item: AdminRequestSummary; timeZone: string; renderedAt: number }) {
  const t = createTranslator(locale, "adminRequests");
  // The row's highlight follows the state when the page was rendered; the chip keeps counting.
  const breached = slaState(item.slaDueAt, renderedAt).state === "breached";
  return (
    <tr className={`${styles.row} ${breached ? styles.rowBreached : ""}`}>
      <th scope="row">
        <Link href={`/requests/${item.id}`} className={`text-label-m ${styles.link}`}>
          {item.reference}
        </Link>
      </th>
      <td className="text-body-s">
        <div className={styles.cellStack}>
          <span>{item.serviceCode}</span>
          {item.model === undefined ? null : <span className={styles.secondary}>{t("model.label", { model: item.model })}</span>}
        </div>
      </td>
      <td className="text-body-s">{t("source.label", { source: item.source })}</td>
      <td className="text-body-s">{item.submittedAt === undefined ? <span className={styles.tertiary}>{t("queue.notSubmitted")}</span> : formatInstant(locale, item.submittedAt, timeZone)}</td>
      <td>
        <div className={styles.cellStack}>
          {item.slaKind === undefined ? null : <span className={`text-caption ${styles.secondary}`}>{t("sla.kind", { kind: item.slaKind })}</span>}
          <SlaTimer locale={locale} kind={item.slaKind ?? "QUOTE"} dueAt={item.slaDueAt} renderedAt={renderedAt} />
        </div>
      </td>
      <td>
        <RequestStatusChip locale={locale} status={item.status} />
      </td>
    </tr>
  );
}

/** The queue while it loads: skeleton rows in the table's layout (States page). */
export function QueueLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminRequests");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
      <div className={styles.tableFrame} role="status" aria-label={t("loading.label")}>
        <div className={styles.skeletonBlock}>
          <SkeletonBar width="30%" />
          {[0, 1, 2, 3].map((row) => (
            <div key={row} className={styles.cellStack}>
              <SkeletonBar width="55%" height="md" />
              <SkeletonBar width="25%" />
            </div>
          ))}
        </div>
      </div>
    </>
  );
}
