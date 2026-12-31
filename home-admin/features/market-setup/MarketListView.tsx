import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { EmptyState, PageHeader, SkeletonBar } from "@/components/states/States";

import type { AdminMarket, GoLiveRequest, MarketStatus } from "./api";
import type { ServerAction } from "./ActionForm";
import type { MarketListState } from "./load";
import styles from "./market-setup.module.css";
import { NewMarketDialog } from "./NewMarketDialog";
import { formatInstant } from "./time";
import { Banner, GoLiveStatusChip, LoadFailureView, MarketStatusChip, marketHref } from "./ui";

/**
 * The market list (Figma "Admin / Markets / List / 1440", node 96:4454): every market of this cell
 * in every status, with a status filter, the KPI tiles (live and in set-up), the checklist
 * progress of each market's last evaluation, the pending go-live requests the caller can see, and
 * the new-market dialog for holders of `markets.create-markets`. The frame's "Cell" column and
 * tile are left out: the contract has no cell field (markets.yaml CELLS; P1.Y4).
 */
export function MarketListView({
  locale,
  state,
  status,
  canCreate,
  create,
}: {
  locale: Locale;
  state: MarketListState;
  status: MarketStatus | null;
  canCreate: boolean;
  create: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const header = (
    <div className={styles.headerRow}>
      <div className={styles.headerText}>
        <PageHeader title={t("list.title")} subtitle={t("list.subtitle")} />
      </div>
      {canCreate && state.kind === "loaded" ? <NewMarketDialog locale={locale} reference={state.reference} action={create} /> : null}
    </div>
  );
  if (state.kind === "failed") return <LoadFailureView locale={locale} failure={state} retryHref="/market-setup" header={header} />;

  const live = state.markets.filter((market) => market.status === "LIVE").length;
  const draft = state.markets.filter((market) => market.status === "DRAFT").length;
  return (
    <>
      {header}
      {status === null ? (
        <div className={styles.kpis}>
          <Kpi title={t("list.kpiLive")} value={live} note={t("list.kpiLiveNote")} locale={locale} />
          <Kpi title={t("list.kpiDraft")} value={draft} note={t("list.kpiDraftNote")} locale={locale} />
        </div>
      ) : null}
      {state.requests.length === 0 ? null : <PendingRequests locale={locale} requests={state.requests} markets={state.markets} />}
      <section className={styles.card} aria-labelledby="markets-table-title">
        <div className={styles.sectionHead}>
          <div>
            <h2 id="markets-table-title" className="text-title-s">
              {t("list.tableTitle")}
            </h2>
            <p className={`text-body-s ${styles.secondary}`}>{t("list.tableSubtitle")}</p>
          </div>
          <nav aria-label={t("list.filterLabel")} className={`text-label-m ${styles.filters}`}>
            {([null, "DRAFT", "LIVE"] as const).map((value) => (
              <Link
                key={value ?? "all"}
                href={value === null ? "/market-setup" : `/market-setup?status=${value}`}
                aria-current={value === status ? "page" : undefined}
                className={`${styles.filter} ${value === status ? styles.filterActive : ""}`}
              >
                {t("list.filter", { status: value ?? "ALL" })}
              </Link>
            ))}
          </nav>
        </div>
        {state.markets.length === 0 ? (
          <EmptyState icon="globe-active" title={t("list.emptyTitle", { status: status ?? "ALL" })} body={t("list.emptyBody")} />
        ) : (
          <MarketTable locale={locale} markets={state.markets} />
        )}
      </section>
      <Banner tone="info" title={t("list.directoryTitle")}>
        <p>{t("list.directoryBody")}</p>
      </Banner>
    </>
  );
}

function Kpi({ locale, title, value, note }: { locale: Locale; title: string; value: number; note: string }) {
  return (
    <div className={styles.kpi}>
      <p className={`text-label-s ${styles.secondary}`}>{title}</p>
      <p className="text-display">{new Intl.NumberFormat(locale).format(value)}</p>
      <p className={`text-caption ${styles.secondary}`}>{note}</p>
    </div>
  );
}

function MarketTable({ locale, markets }: { locale: Locale; markets: readonly AdminMarket[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const list = new Intl.ListFormat(locale, { style: "long", type: "conjunction" });
  return (
    <div className={styles.tableFrame}>
      <table className={styles.table}>
        <caption className="visually-hidden">{t("list.tableTitle")}</caption>
        <thead>
          <tr className={`text-label-s ${styles.head}`}>
            <th scope="col">{t("list.column", { column: "market" })}</th>
            <th scope="col">{t("list.column", { column: "status" })}</th>
            <th scope="col">{t("list.column", { column: "currency" })}</th>
            <th scope="col">{t("list.column", { column: "languages" })}</th>
            <th scope="col">{t("list.column", { column: "checklist" })}</th>
            <th scope="col">
              <span className="visually-hidden">{t("list.column", { column: "open" })}</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {markets.map((market) => (
            <tr key={market.code} className={styles.row}>
              <th scope="row">
                <span className={`text-label-m ${styles.cellStack}`}>
                  {market.name}
                  <span className={`text-caption ${styles.secondary}`}>{t("list.codeAndZone", { code: market.code, zone: market.timeZone })}</span>
                </span>
              </th>
              <td>
                <span className={styles.chips}>
                  <MarketStatusChip locale={locale} status={market.status} />
                  {market.pendingGoLiveRequestId === undefined ? null : <GoLiveStatusChip locale={locale} status="PENDING" />}
                </span>
              </td>
              <td className="text-body-s">{market.defaultCurrency}</td>
              <td className="text-body-s">{list.format(market.languages)}</td>
              <td className="text-body-s">
                {market.pack === undefined
                  ? t("list.checklistUnknown")
                  : t("list.checklistProgress", { done: market.pack.itemsDone, total: market.pack.itemsTotal, complete: String(market.pack.complete) })}
              </td>
              <td>
                <Link className={`text-label-m ${styles.link}`} href={marketHref(market.code)} aria-label={t("list.openMarket", { name: market.name })}>
                  {t("list.open")}
                </Link>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/**
 * The go-live requests awaiting the owner's decision. The owner account sees every market's (it is
 * how the owner finds what to decide); others see those of markets they may view.
 */
function PendingRequests({ locale, requests, markets }: { locale: Locale; requests: readonly GoLiveRequest[]; markets: readonly AdminMarket[] }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <section className={styles.card} aria-labelledby="pending-requests-title">
      <h2 id="pending-requests-title" className="text-title-s">
        {t("list.pendingTitle")}
      </h2>
      <ul className={styles.checklist}>
        {requests.map((request) => {
          const market = markets.find((candidate) => candidate.code === request.marketCode);
          return (
            <li key={request.id} className={styles.checkGroup}>
              <div className={styles.checkItems}>
                <div className={styles.checkItemHead}>
                  <span className="text-label-m">{t("market.title", { name: market?.name ?? request.marketCode, code: request.marketCode })}</span>
                  <span className={styles.chips}>
                    <GoLiveStatusChip locale={locale} status={request.status} />
                    <Link className={`text-label-m ${styles.link}`} href={marketHref(request.marketCode, "go-live")}>
                      {request.callerCanDecide ? t("list.review") : t("list.open")}
                    </Link>
                  </span>
                </div>
                <p className={`text-body-s ${styles.secondary}`}>{t("goLive.requestedAt", { when: market === undefined ? request.requestedAt : formatInstant(locale, request.requestedAt, market.timeZone) })}</p>
              </div>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

/** The market list while it loads: skeleton rows in the table's layout (States page). */
export function MarketListLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <>
      <PageHeader title={t("list.title")} subtitle={t("list.subtitle")} />
      <div className={styles.tableFrame} role="status" aria-label={t("loading.label")}>
        {[0, 1, 2].map((row) => (
          <div key={row} className={styles.skeletonBlock}>
            <SkeletonBar width="40%" height="md" />
            <SkeletonBar width="25%" />
          </div>
        ))}
      </div>
    </>
  );
}
