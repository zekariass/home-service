import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import type { ReactNode } from "react";

import { Icon } from "@/components/ui/Icon";
import styles from "@/features/account/Account.module.css";

/** The add and edit pages: a way back to the list, the title, then the form. */
export function AddressPageFrame({ locale, title, children }: { locale: Locale; title: string; children: ReactNode }) {
  const t = createTranslator(locale, "websiteAccount");
  return (
    <>
      <div className={styles.stack}>
        <Link href={`/${locale}/account/addresses`} className={`text-label-l ${styles.backLink}`}>
          <Icon name="chevron-left" size={20} />
          {t("addresses.backToList")}
        </Link>
        <h1 className="text-title-l">{title}</h1>
      </div>
      {children}
    </>
  );
}
