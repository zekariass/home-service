import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { PageHeader } from "@/components/states/States";

import { approvalBlock, goLiveRequestBlock, showsGoLiveDecision, unmetItems, type MarketSetupAbilities, type Viewer } from "./access";
import type { ServerAction } from "./ActionForm";
import type { AdminMarket, GoLiveRequest, MarketPack } from "./api";
import { GoLiveDecisionForms, RequestGoLiveForm, WithdrawGoLiveForm } from "./GoLiveForms";
import type { GoLiveState } from "./load";
import { itemAnchor, MarketBasics } from "./MarketPackView";
import styles from "./market-setup.module.css";
import { formatInstant } from "./time";
import { Banner, Fact, GoLiveStatusChip, itemName, LoadFailureView, MarketHeader, marketHref } from "./ui";

export interface GoLiveActions {
  readonly request: ServerAction;
  readonly withdraw: ServerAction;
  readonly decide: ServerAction;
}

/**
 * Go-live review and approval (Figma "Admin / Markets / Go-live review / 1440", node 101:5405).
 * Going live takes two people (D16): a super admin requests it once the Market Pack is complete,
 * and only the owner account approves or rejects it, never its own request. The page shows the
 * Market Pack as evaluated now with its fingerprint; the owner's approval sends that fingerprint
 * back, so the owner approves what they saw and what was requested. Approve and reject appear
 * only when the API says this caller may decide (`callerCanDecide`), never from a permission.
 */
export function GoLiveView({
  locale,
  state,
  abilities,
  viewer,
  actions,
  code,
}: {
  locale: Locale;
  state: GoLiveState;
  abilities: Pick<MarketSetupAbilities, "requestGoLive">;
  viewer: Pick<Viewer, "staffId">;
  actions: GoLiveActions;
  code: string;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={marketHref(code, "go-live")} header={<PageHeader title={t("goLive.title")} />} />;
  }
  const { market, pack, request } = state;
  return (
    <>
      <MarketHeader locale={locale} market={market} tab="go-live" title={t("goLive.title")} subtitle={t("goLive.subtitle")} />
      <div className={styles.columns}>
        <div className={styles.main}>
          <PackSummary locale={locale} market={market} pack={pack} />
          {market.status === "LIVE" ? (
            <Banner tone="info" title={t("goLive.liveTitle")}>
              <p>{t("goLive.liveBody", { when: market.liveSince === undefined ? "" : formatInstant(locale, market.liveSince, market.timeZone) })}</p>
            </Banner>
          ) : request === null ? (
            <RequestCard locale={locale} market={market} pack={pack} abilities={abilities} action={actions.request} />
          ) : (
            <PendingRequest locale={locale} market={market} pack={pack} request={request} abilities={abilities} viewer={viewer} actions={actions} />
          )}
        </div>
        <aside className={styles.side}>
          <MarketBasics locale={locale} market={market} />
        </aside>
      </div>
    </>
  );
}

/** The Market Pack as evaluated for this page, with its fingerprint and the items not done. */
function PackSummary({ locale, market, pack }: { locale: Locale; market: AdminMarket; pack: MarketPack }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const unmet = unmetItems(pack);
  return (
    <section className={styles.card} aria-labelledby="go-live-pack-title">
      <div className={styles.sectionHead}>
        <h2 id="go-live-pack-title" className="text-title-s">
          {t("goLive.packTitle")}
        </h2>
        <span className="text-label-m">{t("pack.progress", { done: pack.items.length - unmet.length, total: pack.items.length })}</span>
      </div>
      <dl className={styles.facts}>
        <Fact label={t("goLive.evaluatedAt")}>{formatInstant(locale, pack.evaluatedAt, market.timeZone)}</Fact>
        <Fact label={t("goLive.fingerprint")}>
          <span className={`text-caption ${styles.fingerprint}`}>{pack.fingerprint}</span>
        </Fact>
      </dl>
      {unmet.length === 0 ? null : (
        <Banner tone="warning" title={t("pack.unmetTitle", { count: unmet.length })}>
          <ul className={styles.errorList} aria-label={t("goLive.unmetLabel")}>
            {unmet.map((item) => (
              <li key={item.code}>
                <a className={styles.link} href={`${marketHref(market.code)}#${itemAnchor(item.code)}`}>
                  {itemName(locale, item.code)}
                </a>
              </li>
            ))}
          </ul>
        </Banner>
      )}
    </section>
  );
}

/** The request form of a DRAFT market without a pending request, disabled until the pack is complete. */
function RequestCard({
  locale,
  market,
  pack,
  abilities,
  action,
}: {
  locale: Locale;
  market: AdminMarket;
  pack: MarketPack;
  abilities: Pick<MarketSetupAbilities, "requestGoLive">;
  action: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const block = goLiveRequestBlock(market, pack, abilities);
  return (
    <section className={styles.card} aria-labelledby="go-live-request-title">
      <h2 id="go-live-request-title" className="text-title-s">
        {t("goLive.requestTitle")}
      </h2>
      <p className={`text-body-s ${styles.secondary}`}>{t("goLive.requestBody")}</p>
      {block === null ? null : (
        <p className={`text-body-s ${block === "incomplete" ? styles.fieldError : styles.secondary}`} role={block === "incomplete" ? "alert" : undefined}>
          {t("goLive.requestBlock", { block })}
        </p>
      )}
      {abilities.requestGoLive ? <RequestGoLiveForm locale={locale} market={market.code} action={action} block={block} /> : null}
    </section>
  );
}

/** The pending request: what was requested, its withdrawal, and the owner's decision. */
function PendingRequest({
  locale,
  market,
  pack,
  request,
  abilities,
  viewer,
  actions,
}: {
  locale: Locale;
  market: AdminMarket;
  pack: MarketPack;
  request: GoLiveRequest;
  abilities: Pick<MarketSetupAbilities, "requestGoLive">;
  viewer: Pick<Viewer, "staffId">;
  actions: GoLiveActions;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const ref = { market: market.code, requestId: request.id, lockVersion: request.lockVersion };
  const block = approvalBlock(request, pack);
  const ownRequest = viewer.staffId !== null && request.requestedBy === viewer.staffId;
  return (
    <>
      <section className={styles.card} aria-labelledby="go-live-pending-title">
        <div className={styles.sectionHead}>
          <h2 id="go-live-pending-title" className="text-title-s">
            {t("goLive.pendingTitle")}
          </h2>
          <GoLiveStatusChip locale={locale} status={request.status} />
        </div>
        <dl className={styles.facts}>
          <Fact label={t("goLive.requestedBy")}>{request.requestedBy}</Fact>
          <Fact label={t("goLive.requestedAtLabel")}>{formatInstant(locale, request.requestedAt, market.timeZone)}</Fact>
          {request.note === undefined ? null : <Fact label={t("goLive.note")}>{request.note}</Fact>}
          <Fact label={t("goLive.requestFingerprint")}>
            <span className={`text-caption ${styles.fingerprint}`}>{request.packFingerprint}</span>
          </Fact>
        </dl>
        {pack.fingerprint === request.packFingerprint ? null : (
          <Banner tone="warning" role="status" title={t("goLive.changedTitle")}>
            <p>{t("goLive.changedBody")}</p>
          </Banner>
        )}
        {abilities.requestGoLive && request.status === "PENDING" ? <WithdrawGoLiveForm locale={locale} request={ref} action={actions.withdraw} /> : null}
      </section>
      <section className={styles.card} aria-labelledby="go-live-owner-title">
        <h2 id="go-live-owner-title" className="text-title-s">
          {t("goLive.ownerTitle")}
        </h2>
        {showsGoLiveDecision(request, viewer) ? (
          <>
            <p className={`text-body-s ${styles.secondary}`}>{t("goLive.ownerBody")}</p>
            <GoLiveDecisionForms locale={locale} request={ref} reviewedFingerprint={pack.fingerprint} block={block} action={actions.decide} />
          </>
        ) : (
          <p className={`text-body-s ${styles.secondary}`}>{ownRequest ? t("goLive.ownRequest") : t("goLive.ownerOnly")}</p>
        )}
      </section>
    </>
  );
}
