import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import type { ReactNode } from "react";

import { Icon } from "@/components/ui/Icon";
import { entriesOf, localizedHref } from "@/lib/navigation/entry";
import { navigationRegistry } from "@/lib/navigation/registry";

import styles from "./Shell.module.css";

/**
 * The site header (Figma "Customer web / Landing / 1440", 36:4): the wordmark, the header links of
 * the navigation registry, then the market, the language switch and the account link. Those three
 * depend on the request (cookies, path), so the layout passes them in as slots behind Suspense and
 * the rest of the header is prerendered.
 *
 * OPEN-QUESTION (D3, brand): the wordmark is the placeholder name "home-service" in the brand
 * font; the real name and logo come with D3.
 */
export function SiteHeader({
  locale,
  market,
  languageSwitch,
  account,
}: {
  locale: Locale;
  market: ReactNode;
  languageSwitch: ReactNode;
  account: ReactNode;
}) {
  const t = createTranslator(locale, "websiteShell");
  const links = entriesOf(navigationRegistry, "header");
  return (
    <header className={styles.header}>
      <div className={`page-width ${styles.bar}`}>
        <Link href={`/${locale}`} className={`text-title-s ${styles.brand}`} aria-label={t("brand.home")}>
          {t("brand.name")}
        </Link>
        {links.length > 0 && (
          <nav aria-label={t("header.navigationLabel")} className={styles.nav}>
            <ul className={styles.navList}>
              {links.map((entry) => (
                <li key={entry.id}>
                  <Link href={localizedHref(locale, entry.href)} className={`text-label-l ${styles.navLink}`}>
                    {entry.icon !== null && <Icon name={entry.icon} size={20} />}
                    {createTranslator(locale, entry.namespace)(entry.labelKey as never)}
                  </Link>
                </li>
              ))}
            </ul>
          </nav>
        )}
        <div className={styles.tools}>
          {market}
          {languageSwitch}
          {account}
        </div>
      </div>
    </header>
  );
}

/** The account link: "My account" when signed in, else "Sign in". */
export function AccountLink({ locale, signedIn }: { locale: Locale; signedIn: boolean }) {
  const t = createTranslator(locale, "websiteShell");
  return signedIn ? (
    <Link href={`/${locale}/account`} className={`text-label-l ${styles.accountLink}`}>
      <Icon name="user" size={20} />
      {t("header.account")}
    </Link>
  ) : (
    <Link href={`/${locale}/sign-in`} className={`text-label-l ${styles.accountLink}`}>
      {t("header.signIn")}
    </Link>
  );
}

/** What the account slot shows before the session is read: nothing that could be wrong. */
export function AccountLinkPlaceholder() {
  return <span className={styles.accountPlaceholder} aria-hidden="true" />;
}

/** The skip link, the first focusable element of every page (WCAG 2.4.1). */
export function SkipLink({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <a href="#main-content" className={`text-label-l ${styles.skipLink}`}>
      {t("skipToContent")}
    </a>
  );
}

export function SiteFooter({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <footer className={styles.footer}>
      <div className={`page-width ${styles.footerInner}`}>
        <p className={`text-title-s ${styles.footerBrand}`}>{t("brand.name")}</p>
        <p className="text-body-m">{t("footer.tagline")}</p>
      </div>
    </footer>
  );
}
