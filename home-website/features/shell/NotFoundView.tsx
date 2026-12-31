import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { buttonClass } from "@/components/ui/ui";

import styles from "./NotFound.module.css";

/**
 * "Page not found": the 404 page (app/[locale]/not-found.tsx), and an account page for a record
 * that does not exist (an ID that is not one, or one the API does not know). Such a page renders
 * this itself instead of calling notFound(): with Cache Components a notFound() thrown while a page
 * renders comes after the response has begun, and its document has an empty body that only a
 * script fills in, so without JavaScript the page was blank. The page keeps its 200 (a 404 status
 * comes only with that document) and its robots noindex. `pageWidth` is false inside the account's
 * frame, which has its own.
 */
export function NotFoundView({ locale, pageWidth = true }: { locale: Locale; pageWidth?: boolean }) {
  const t = createTranslator(locale, "websiteShell");
  return (
    <div className={pageWidth ? `page-width ${styles.page}` : styles.page}>
      <h1 className="text-title-l">{t("notFound.title")}</h1>
      <p className="text-body-l">{t("notFound.body")}</p>
      <Link href={`/${locale}`} className={buttonClass("primary")}>
        {t("notFound.home")}
      </Link>
    </div>
  );
}
