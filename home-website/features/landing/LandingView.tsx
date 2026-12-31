import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Icon } from "@/components/ui/Icon";
import { buttonClass } from "@/components/ui/ui";

import styles from "./Landing.module.css";

/*
 * The landing page (Figma "Customer web / Landing / 1440", 36:4, and "/ 390", 36:717): the hero
 * and "How it works". The design's service cards with "From ETB …" prices, the payment-method
 * line, the vetting list and the contact band are left out: prices come from the published price
 * book (no hardcoded prices, Design §5.2), payment methods from billing, and the catalogue and
 * booking screens are later tasks (Follow-ups).
 */
const STEPS = [1, 2, 3] as const;

export function LandingView({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <>
      <section className={styles.hero} aria-labelledby="landing-title">
        <div className={`page-width ${styles.heroInner}`}>
          <div className={styles.heroText}>
            <p className={`text-label-s ${styles.eyebrow}`}>{t("landing.eyebrow")}</p>
            <h1 id="landing-title" className={`text-web-display ${styles.title}`}>
              {t("landing.title")}
            </h1>
            <p className={`text-body-l ${styles.lead}`}>{t("landing.lead")}</p>
            <div>
              <Link href={`/${locale}/account`} className={buttonClass("primary")}>
                {t("landing.cta")}
              </Link>
            </div>
          </div>
          <div className={styles.heroArt} aria-hidden="true">
            <Icon name="home" size={32} />
          </div>
        </div>
      </section>
      <section id="how-it-works" className={styles.steps} aria-labelledby="how-it-works-title">
        <div className="page-width">
          <h2 id="how-it-works-title" className="text-title-l">
            {t("landing.howItWorks")}
          </h2>
          <ol className={styles.stepList}>
            {STEPS.map((number) => (
              <li key={number} className={styles.step}>
                <span className={`text-label-l ${styles.stepNumber}`} aria-hidden="true">
                  {number}
                </span>
                <div>
                  <h3 className="text-title-s">
                    <span className="visually-hidden">{t("landing.step", { number })}: </span>
                    {t(`landing.step${number}.title`)}
                  </h3>
                  <p className={`text-body-m ${styles.stepBody}`}>{t(`landing.step${number}.body`)}</p>
                </div>
              </li>
            ))}
          </ol>
        </div>
      </section>
    </>
  );
}
