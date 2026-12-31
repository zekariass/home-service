"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import { usePathname } from "next/navigation";

import { Icon } from "@/components/ui/Icon";
import { entriesOf, localizedHref } from "@/lib/navigation/entry";
import { navigationRegistry } from "@/lib/navigation/registry";

import styles from "./Account.module.css";

/**
 * The account area's side navigation (Figma "Customer web / Account / … / 1440", 40:1034), a row
 * of chips at 390 (40:1726). Entries come from the navigation registry, in their `order`.
 */
export function AccountNav({ locale }: { locale: Locale }) {
  return <AccountNavList locale={locale} pathname={usePathname()} />;
}

/** The navigation; `pathname` marks the current page, and is null before the path is known. */
export function AccountNavList({ locale, pathname }: { locale: Locale; pathname: string | null }) {
  const t = createTranslator(locale, "websiteAccount");
  const entries = entriesOf(navigationRegistry, "account");
  return (
    <nav aria-label={t("nav.label")} className={styles.nav}>
      <ul className={styles.navList}>
        {entries.map((entry) => {
          const href = localizedHref(locale, entry.href);
          const current = pathname === href || (entry.href !== "/account" && pathname?.startsWith(`${href}/`) === true);
          return (
            <li key={entry.id}>
              <Link href={href} className={`text-label-l ${styles.navLink}`} aria-current={current ? "page" : undefined}>
                {entry.icon !== null && <Icon name={entry.icon} size={20} />}
                {createTranslator(locale, entry.namespace)(entry.labelKey as never)}
              </Link>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
