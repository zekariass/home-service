import { createTranslator, locales, type Locale } from "@home-service/i18n/admin";

import { selectLocale } from "@/app/actions";

import styles from "./LanguageSwitch.module.css";

/**
 * Switches the console between English and Amharic. Each language is named in itself, so the
 * other language's button is readable to someone who cannot read the current one.
 */
export function LanguageSwitch({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminShell");
  const others = locales.filter((candidate) => candidate !== locale);
  return (
    <form action={selectLocale} className={styles.form} aria-label={t("language.label")}>
      {others.map((other) => (
        <button key={other} type="submit" name="locale" value={other} lang={other} className={`text-label-m ${styles.button}`}>
          {t(`language.${other}`)}
        </button>
      ))}
    </form>
  );
}
