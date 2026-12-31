import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { ui } from "@/components/ui/ui";
import type { CustomerProfile } from "@/lib/api/customer";
import { formatPhoneNumber } from "@/lib/market/market";

import styles from "./Account.module.css";

/** The account's overview: who is signed in, and the parts of the account built so far. */
export function OverviewView({ locale, profile, addressCount }: { locale: Locale; profile: CustomerProfile; addressCount: number | null }) {
  const t = createTranslator(locale, "websiteAccount");
  return (
    <>
      <header className={styles.stack}>
        <h1 className="text-title-l">{profile.firstName ? t("overview.greeting", { name: profile.firstName }) : t("overview.greetingNoName")}</h1>
        <p className={`text-body-m ${styles.secondary}`}>
          {t("overview.signedInWith", { phone: formatPhoneNumber(profile.phoneNumber, profile.marketCode) })}
        </p>
      </header>
      <div className={styles.cards}>
        <section className={ui.card} aria-labelledby="overview-addresses">
          <div className={styles.cardBody}>
            <h2 id="overview-addresses" className="text-title-s">
              {t("overview.addresses.title")}
            </h2>
            {addressCount !== null && <p className={`text-body-m ${styles.secondary}`}>{t("overview.addresses.count", { count: addressCount })}</p>}
          </div>
          <Link href={`/${locale}/account/addresses`} className="text-label-l">
            {t("overview.addresses.link")}
          </Link>
        </section>
        <section className={ui.card} aria-labelledby="overview-settings">
          <div className={styles.cardBody}>
            <h2 id="overview-settings" className="text-title-s">
              {t("overview.settings.title")}
            </h2>
            <p className={`text-body-m ${styles.secondary}`}>{t("overview.settings.body")}</p>
          </div>
          <Link href={`/${locale}/account/settings`} className="text-label-l">
            {t("overview.settings.link")}
          </Link>
        </section>
      </div>
    </>
  );
}
