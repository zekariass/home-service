import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import type { ReactNode } from "react";

import { Icon } from "@/components/ui/Icon";
import { buttonClass, Notice } from "@/components/ui/ui";

import styles from "./SignIn.module.css";

/** The sign-in card: one task per page, centred (the mobile frames, in the website's layout). */
export function SignInCard({ title, lead, children }: { title: string; lead?: ReactNode; children: ReactNode }) {
  return (
    <div className={`page-width ${styles.page}`}>
      <section className={styles.card} aria-labelledby="sign-in-title">
        <h1 id="sign-in-title" className="text-title-l">
          {title}
        </h1>
        {lead !== undefined && <p className={`text-body-l ${styles.lead}`}>{lead}</p>}
        {children}
      </section>
    </div>
  );
}

/** Sign-in cannot work on this server: no API address or no session keys. */
export function SignInNotConfigured({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "websiteSignIn");
  return (
    <SignInCard title={t("phone.title")}>
      <Notice tone="warning" role="alert">
        {t("errors.notConfigured")}
      </Notice>
    </SignInCard>
  );
}

/** Figma "01 Sign-in / Locked out" (23:300). */
export function LockedView({ locale, minutes }: { locale: Locale; minutes: number | null }) {
  const t = createTranslator(locale, "websiteSignIn");
  return (
    <SignInCard title={t("locked.title")}>
      <div className={styles.lockedIcon} aria-hidden="true">
        <Icon name="clock" size={32} />
      </div>
      <p className="text-body-l">{minutes === null ? t("locked.bodyLater") : t("locked.body", { minutes })}</p>
      <Link href={`/${locale}`} className={buttonClass("secondary", { fullWidth: true })}>
        {t("locked.back")}
      </Link>
    </SignInCard>
  );
}
