import { createTranslator, type Locale, type MessageKey, type Namespace } from "@home-service/i18n/admin";
import type { ReactNode } from "react";

import { selectMarket, signOut } from "@/app/actions";
import type { NavigationEntry } from "@/lib/navigation/entry";
import type { MarketContext } from "@/lib/market/server";

import { LanguageSwitch } from "./LanguageSwitch";
import { MarketSwitcher, type MarketOption } from "./MarketSwitcher";
import { SideNavigation } from "./SideNavigation";
import styles from "./ConsoleShell.module.css";

/** A navigation entry's label, from the feature's own namespace. */
export function navigationLabel(locale: Locale, entry: NavigationEntry): string {
  const translate = createTranslator(locale, entry.namespace as Namespace) as (key: MessageKey<Namespace>) => string;
  return translate(entry.labelKey as MessageKey<Namespace>);
}

/** The switcher's options: each market's translated name and its currency, as the Market chip shows them. */
export function marketOptions(locale: Locale, context: MarketContext): MarketOption[] {
  if (context.kind !== "loaded") return [];
  const t = createTranslator(locale, "adminShell");
  return context.markets.map((market) => ({
    code: market.code,
    label: t("market.option", { name: t("market.name", { code: market.code, name: market.name }), currency: market.defaultCurrency.code }),
  }));
}

/**
 * The admin console's frame (Admin console page, "Admin shell"): the sidebar with the product
 * name, the market switcher, the role-aware navigation and the signed-in role, and the workspace
 * with its top bar. Pages render inside `children`.
 */
export function ConsoleShell({
  locale,
  displayName,
  roleLabel,
  entries,
  market,
  children,
}: {
  locale: Locale;
  displayName: string;
  roleLabel: string;
  /** The navigation entries the staff member may open, already filtered. */
  entries: readonly NavigationEntry[];
  market: MarketContext;
  children: ReactNode;
}) {
  const t = createTranslator(locale, "adminShell");
  const options = marketOptions(locale, market);
  const selected = market.kind === "loaded" ? market.selected : null;
  return (
    <div className={styles.frame}>
      <aside className={styles.sidebar}>
        <div className={styles.brand}>
          <p className={`text-title-s ${styles.product}`}>{t("app.name")}</p>
          <p className={`text-label-s ${styles.secondary}`}>{t("app.title")}</p>
        </div>
        <div className={styles.market}>
          <p className={`text-label-s ${styles.secondary}`}>{t("market.label")}</p>
          {selected !== null && options.length > 0 ? (
            <MarketSwitcher
              action={selectMarket}
              options={options}
              selected={selected}
              label={t("market.switcherLabel")}
              applyLabel={t("market.apply")}
            />
          ) : (
            <p className={`text-body-s ${styles.secondary}`}>{t("market.unavailable")}</p>
          )}
        </div>
        <SideNavigation
          label={t("navigation.label")}
          items={entries.map((entry) => ({ id: entry.id, href: entry.href, icon: entry.icon, label: navigationLabel(locale, entry) }))}
        />
        <div className={styles.spacer} />
        <div className={styles.role}>
          <p className="text-label-m">{roleLabel}</p>
          <p className={`text-body-s ${styles.secondary}`}>{t("navigation.footerHint")}</p>
          <form action={signOut}>
            <button type="submit" className={`text-label-m ${styles.signOut}`}>
              {t("session.signOut")}
            </button>
          </form>
        </div>
      </aside>
      <div className={styles.workspace}>
        <header className={styles.topBar}>
          <div className={styles.topBarActions}>
            <LanguageSwitch locale={locale} />
            <span className={`text-label-s ${styles.avatar}`} aria-hidden="true">
              {Array.from(displayName)[0]?.toLocaleUpperCase(locale)}
            </span>
            <p className="text-label-m">{t("user.label", { name: displayName, role: roleLabel })}</p>
          </div>
        </header>
        <main className={styles.main}>{children}</main>
      </div>
    </div>
  );
}
