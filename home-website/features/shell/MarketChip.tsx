import { createTranslator, type Locale } from "@home-service/i18n/website";

import { selectMarket } from "@/app/actions";
import { Icon } from "@/components/ui/Icon";
import { buttonClass, ui } from "@/components/ui/ui";
import type { Market } from "@/lib/api/markets";
import type { MarketContext } from "@/lib/market/server";

import styles from "./Shell.module.css";

export function marketName(locale: Locale, market: Pick<Market, "code" | "name">): string {
  return createTranslator(locale, "websiteShell")("market.name", { code: market.code, name: market.name });
}

/**
 * The market chip of the header (Figma: "Addis Ababa · ETB"): the market the website acts in and
 * its currency. A visitor can choose another active market (a form, so it works without
 * JavaScript); a signed-in customer's market is the account's, and the chip says so.
 */
export function MarketChip({ locale, context }: { locale: Locale; context: MarketContext }) {
  const t = createTranslator(locale, "websiteShell");
  const current = context.markets?.find((market) => market.code === context.code) ?? null;
  const label =
    current === null
      ? context.code === null
        ? t("market.label")
        : t("market.name", { code: context.code, name: context.code })
      : t("market.current", { market: marketName(locale, current), currency: current.defaultCurrency.code });
  return (
    <details className={styles.market}>
      <summary className={`text-label-m ${styles.marketSummary}`}>
        <Icon name="pin-small" size={16} />
        <span className="visually-hidden">{t("market.label")}: </span>
        <span>{label}</span>
        <Icon name="chevron-down" size={16} />
      </summary>
      <div className={styles.marketPanel}>
        {context.fixedBySession ? (
          <p className="text-body-s">{t("market.signedInNote")}</p>
        ) : context.markets === null || context.markets.length === 0 ? (
          <p className="text-body-s">{t("market.unavailable")}</p>
        ) : (
          <form action={selectMarket}>
            <input type="hidden" name="locale" value={locale} />
            <fieldset className={styles.marketFieldset}>
              <legend className="text-label-l">{t("market.choose")}</legend>
              {context.markets.map((market) => (
                <label key={market.code} className={ui.checkboxRow}>
                  <input type="radio" name="market" value={market.code} defaultChecked={market.code === context.code} className={ui.checkbox} />
                  <span className="text-body-m">
                    {t("market.current", { market: marketName(locale, market), currency: market.defaultCurrency.code })}
                  </span>
                </label>
              ))}
            </fieldset>
            <p className={`text-body-s ${ui.hint}`}>{t("market.note")}</p>
            <button type="submit" className={buttonClass("secondary", { fullWidth: true })}>
              {t("market.apply")}
            </button>
          </form>
        )}
      </div>
    </details>
  );
}

/** Shown while the market is read: the chip's size, without a market that could be wrong. */
export function MarketChipPlaceholder() {
  return <span className={styles.marketPlaceholder} aria-hidden="true" />;
}
