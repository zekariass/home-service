import { createTranslator, type Locale } from "@home-service/i18n/admin";
import Link from "next/link";

import { PageHeader, SkeletonBar } from "@/components/states/States";

import { unmetItems, type MarketSetupAbilities } from "./access";
import type { ServerAction } from "./ActionForm";
import type { AdminMarket, MarketPack, MarketPackItem } from "./api";
import { EvidenceForms } from "./EvidenceForms";
import type { MarketPackState } from "./load";
import styles from "./market-setup.module.css";
import { formatInstant } from "./time";
import { Banner, Fact, failureText, ItemKindChip, ItemStatusChip, itemName, LoadFailureView, MarketHeader, marketHref, MarketStatusChip } from "./ui";

/** The 14 entries of the Market Pack (Design §13.4), the groups of the checklist frame. */
const PACK_SECTIONS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14] as const;

export const itemAnchor = (code: string) => `item-${code}`;

/** The checklist's groups: the items of each Design §13.4 entry, then those of no entry. */
export function packGroups(pack: Pick<MarketPack, "items">): { readonly section: number | null; readonly items: readonly MarketPackItem[] }[] {
  const groups: { section: number | null; items: MarketPackItem[] }[] = PACK_SECTIONS.map((section) => ({
    section,
    items: pack.items.filter((item) => item.packSection === section),
  }));
  groups.push({ section: null, items: pack.items.filter((item) => item.packSection === undefined) });
  return groups.filter((group) => group.items.length > 0);
}

/**
 * The market's Market Pack (Figma "Admin / Markets / Checklist / 1440", node 97:4615): the
 * checklist by Design §13.4 entry, each item with its status (PASSED or FAILED with its reasons in
 * words for an automatic check; MISSING, RECORDED or NOT_APPLICABLE for evidence), the items not
 * done listed first, the evidence forms for holders of `markets.record-pack-evidence`, and the
 * market's basics. The pack is evaluated when read; nothing here decides whether an item passes.
 */
export function MarketPackView({
  locale,
  state,
  abilities,
  actions,
  code,
}: {
  locale: Locale;
  state: MarketPackState;
  abilities: Pick<MarketSetupAbilities, "recordEvidence">;
  actions: { record: ServerAction; withdraw: ServerAction };
  code: string;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={marketHref(code)} header={<PageHeader title={t("pack.title")} />} />;
  }
  const { market, pack } = state;
  const done = pack.items.length - unmetItems(pack).length;
  const unmet = unmetItems(pack);
  return (
    <>
      <MarketHeader locale={locale} market={market} tab="checklist" title={t("pack.title")} subtitle={t("pack.subtitle", { when: formatInstant(locale, pack.evaluatedAt, market.timeZone) })} />
      <div className={styles.columns}>
        <div className={styles.main}>
          <section className={styles.card} aria-labelledby="pack-progress-title">
            <div className={styles.sectionHead}>
              <h2 id="pack-progress-title" className="text-title-s">
                {t("pack.progressTitle")}
              </h2>
              <span className="text-label-m">{t("pack.progress", { done, total: pack.items.length })}</span>
            </div>
            <div
              className={styles.progress}
              role="progressbar"
              aria-valuemin={0}
              aria-valuemax={pack.items.length}
              aria-valuenow={done}
              aria-label={t("pack.progressTitle")}
            >
              <div className={styles.progressBar} style={{ width: `${pack.items.length === 0 ? 0 : (done / pack.items.length) * 100}%` }} />
            </div>
            {pack.complete ? (
              <Banner tone="info" title={t("pack.completeTitle")}>
                <p>{t("pack.completeBody")}</p>
              </Banner>
            ) : (
              <Banner tone="warning" title={t("pack.unmetTitle", { count: unmet.length })}>
                <ul className={styles.errorList}>
                  {unmet.map((item) => (
                    <li key={item.code}>
                      <a className={styles.link} href={`#${itemAnchor(item.code)}`}>
                        {itemName(locale, item.code)}
                      </a>
                    </li>
                  ))}
                </ul>
              </Banner>
            )}
          </section>
          <section className={styles.card} aria-labelledby="pack-checklist-title">
            <h2 id="pack-checklist-title" className="text-title-s">
              {t("pack.checklistTitle")}
            </h2>
            <ol className={styles.checklist}>
              {packGroups(pack).map((group) => (
                <li key={group.section ?? "none"} className={styles.checkGroup}>
                  <span className={`text-label-m ${styles.checkNumber}`}>{group.section ?? ""}</span>
                  <div className={styles.checkItems}>
                    <h3 className="text-label-l">{t("pack.group", { section: group.section === null ? "none" : `s${group.section}` })}</h3>
                    {group.items.map((item) => (
                      <PackItem key={item.code} locale={locale} market={market} item={item} canRecord={abilities.recordEvidence} actions={actions} />
                    ))}
                  </div>
                </li>
              ))}
            </ol>
          </section>
        </div>
        <aside className={styles.side}>
          <MarketBasics locale={locale} market={market} />
          <section className={styles.card} aria-labelledby="pack-next-title">
            <h2 id="pack-next-title" className="text-title-s">
              {t("pack.nextTitle")}
            </h2>
            <p className={`text-body-s ${styles.secondary}`}>{pack.complete ? t("pack.nextComplete") : t("pack.nextIncomplete")}</p>
            <Link className={`text-label-l ${styles.linkButton}`} href={marketHref(market.code, "go-live")}>
              {t("pack.goLiveLink")}
            </Link>
          </section>
        </aside>
      </div>
    </>
  );
}

function PackItem({
  locale,
  market,
  item,
  canRecord,
  actions,
}: {
  locale: Locale;
  market: AdminMarket;
  item: MarketPackItem;
  canRecord: boolean;
  actions: { record: ServerAction; withdraw: ServerAction };
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <div id={itemAnchor(item.code)} className={styles.checkItem}>
      <div className={styles.checkItemHead}>
        <span className="text-label-m">{itemName(locale, item.code)}</span>
        <span className={styles.chips}>
          <ItemKindChip locale={locale} kind={item.kind} />
          <ItemStatusChip locale={locale} status={item.status} />
        </span>
      </div>
      {item.failures.length === 0 ? null : (
        <ul className={`text-body-s ${styles.failures}`} aria-label={t("pack.failuresLabel")}>
          {item.failures.map((failure, index) => (
            <li key={`${failure.code}-${index}`}>{failureText(locale, failure)}</li>
          ))}
        </ul>
      )}
      {item.evidence === undefined ? null : (
        <p className={`text-body-s ${styles.secondary}`}>
          {t("evidence.recorded", {
            reference: item.evidence.reference,
            by: item.evidence.recordedBy,
            when: formatInstant(locale, item.evidence.recordedAt, market.timeZone),
          })}
          {item.evidence.note === undefined ? null : ` ${item.evidence.note}`}
        </p>
      )}
      {item.kind === "EVIDENCE" && canRecord ? <EvidenceForms locale={locale} market={market.code} item={item} actions={actions} /> : null}
    </div>
  );
}

/** The market's basics, as the frame's side card: what `general` set and the market's status. */
export function MarketBasics({ locale, market }: { locale: Locale; market: AdminMarket }) {
  const t = createTranslator(locale, "adminMarketSetup");
  const list = new Intl.ListFormat(locale, { style: "long", type: "conjunction" });
  return (
    <section className={styles.card} aria-labelledby="market-basics-title">
      <h2 id="market-basics-title" className="text-title-s">
        {t("basics.title")}
      </h2>
      <dl className={styles.facts}>
        <Fact label={t("basics.code")}>{market.code}</Fact>
        <Fact label={t("basics.status")}>
          <MarketStatusChip locale={locale} status={market.status} />
        </Fact>
        <Fact label={t("basics.currency")}>{market.defaultCurrency}</Fact>
        <Fact label={t("basics.languages")}>{list.format(market.languages)}</Fact>
        <Fact label={t("basics.defaultLanguage")}>{market.defaultLanguage}</Fact>
        <Fact label={t("basics.timeZone")}>{market.timeZone}</Fact>
        {market.liveSince === undefined ? null : <Fact label={t("basics.liveSince")}>{formatInstant(locale, market.liveSince, market.timeZone)}</Fact>}
        <Fact label={t("basics.createdAt")}>{formatInstant(locale, market.createdAt, market.timeZone)}</Fact>
      </dl>
    </section>
  );
}

/** A market page while it loads. */
export function MarketPageLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <>
      <PageHeader title={t("navigation.label")} />
      <div className={styles.card} role="status" aria-label={t("loading.label")}>
        {[0, 1, 2, 3].map((row) => (
          <div key={row} className={styles.skeletonBlock}>
            <SkeletonBar width="45%" height="md" />
            <SkeletonBar width="70%" />
          </div>
        ))}
      </div>
    </>
  );
}
