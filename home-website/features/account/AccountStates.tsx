import { createTranslator, type Locale } from "@home-service/i18n/website";

import { signInAgain } from "@/app/actions";
import { buttonClass, Notice } from "@/components/ui/ui";
import { ErrorState } from "@/features/shell/States";
import type { ApiProblem } from "@/lib/api/http";

import styles from "./Account.module.css";

/** The API refused the session (revoked, or signed out on another device). */
export function SessionEnded({ locale, returnTo }: { locale: Locale; returnTo: string }) {
  const t = createTranslator(locale, "websiteAccount");
  return (
    <div className={styles.stack}>
      <Notice tone="warning" title={t("session.expiredTitle")} role="alert">
        <p>{t("session.expired")}</p>
      </Notice>
      <form action={signInAgain}>
        <input type="hidden" name="locale" value={locale} />
        <input type="hidden" name="returnTo" value={returnTo} />
        <button type="submit" className={buttonClass("primary")}>
          {t("session.signInAgain")}
        </button>
      </form>
    </div>
  );
}

/** A failed load of an account page. */
export function AccountProblem({ locale, problem, returnTo }: { locale: Locale; problem: ApiProblem; returnTo: string }) {
  if (problem.status === 401) return <SessionEnded locale={locale} returnTo={returnTo} />;
  return <ErrorState locale={locale} reference={problem.correlationId} />;
}
