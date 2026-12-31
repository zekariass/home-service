import { createTranslator, type Locale } from "@home-service/i18n/website";
import type { ReactNode } from "react";

import { Notice } from "@/components/ui/ui";

import styles from "./States.module.css";

/** A failed load: what happened, what to do, and the correlation ID for support. */
export function ErrorState({ locale, reference, action }: { locale: Locale; reference?: string | null; action?: ReactNode }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <div className={styles.state}>
      <Notice tone="danger" title={t("states.errorTitle")} role="alert">
        <p>{t("states.errorBody")}</p>
        {reference ? <p className={styles.reference}>{t("states.errorReference", { reference })}</p> : null}
      </Notice>
      {action}
    </div>
  );
}

/** A part of the website whose configuration (API address, session keys) is missing. */
export function NotConfiguredState({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <div className={styles.state}>
      <Notice tone="warning" title={t("states.notConfiguredTitle")} role="alert">
        <p>{t("states.notConfigured")}</p>
      </Notice>
    </div>
  );
}

/** A loading placeholder in the layout of the content it stands for; announced once. */
export function LoadingState({ locale, rows = 3 }: { locale: Locale; rows?: number }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <div className={styles.loading} role="status">
      <span className="visually-hidden">{t("states.loading")}</span>
      {Array.from({ length: rows }, (_, index) => (
        <span key={index} className={styles.skeleton} aria-hidden="true" />
      ))}
    </div>
  );
}
