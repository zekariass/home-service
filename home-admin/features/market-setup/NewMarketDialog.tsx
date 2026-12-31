"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useId, useRef } from "react";

import { Icon } from "@/components/Icon";

import { ActionForm, Checkbox, errorsOf, TextField, type ServerAction } from "./ActionForm";
import type { Currency, InputError, Language } from "./api";
import { CALENDARS, CLOCKS, CURRENCY_DISPLAYS, ROUNDING_MODES, TIME_CONVENTIONS } from "./enums";
import styles from "./market-setup.module.css";
import { Banner, fieldErrorText } from "./ui";

/** The IANA time zones this browser knows, for the time zone field's suggestions; the backend validates the value. */
function timeZones(): readonly string[] {
  try {
    return Intl.supportedValuesOf("timeZone");
  } catch {
    return [];
  }
}

function Select({
  locale,
  name,
  label,
  options,
  errors,
  pointer,
  hint,
}: {
  locale: Locale;
  name: string;
  label: string;
  options: readonly { value: string; label: string }[];
  errors: readonly InputError[];
  pointer: string;
  hint?: string;
}) {
  const id = useId();
  const t = createTranslator(locale, "adminMarketSetup");
  const mine = errors.filter((error) => error.pointer === pointer || error.pointer.startsWith(`${pointer}/`));
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      {/* No option is preselected: the contract gives these no default (Q5), so staff choose. */}
      <select id={id} name={name} defaultValue="" required aria-invalid={mine.length > 0} aria-describedby={`${id}-note`} className={`text-body-m ${styles.select}`}>
        <option value="" disabled>
          {t("newMarket.choose")}
        </option>
        {options.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>
      <span id={`${id}-note`} className={`text-body-s ${mine.length > 0 ? styles.fieldError : styles.secondary}`}>
        {mine.length > 0 ? mine.map((error) => fieldErrorText(locale, error)).join(" ") : hint}
      </span>
    </div>
  );
}

function Choices({ legend, name, options, errors, locale, pointer }: { legend: string; name: string; options: readonly { value: string; label: string }[]; errors: readonly InputError[]; locale: Locale; pointer: string }) {
  const mine = errors.filter((error) => error.pointer === pointer || error.pointer.startsWith(`${pointer}/`));
  return (
    <fieldset className={styles.field}>
      <legend className="text-label-m">{legend}</legend>
      <div className={styles.checkboxes}>
        {options.map((option) => (
          <Checkbox key={option.value} name={name} value={option.value} label={option.label} />
        ))}
      </div>
      {mine.length > 0 ? <span className={`text-body-s ${styles.fieldError}`}>{mine.map((error) => fieldErrorText(locale, error)).join(" ")}</span> : null}
    </fieldset>
  );
}

/**
 * The new-market dialog (Figma node 102:5643): creates a DRAFT market with its `general` settings
 * (createAdminMarket, with an Idempotency-Key per user action). Currencies and languages come from
 * the platform reference data of this cell; the time zone is typed (the browser suggests IANA
 * zones). Nothing is preselected for the rounding, the currency display, the calendars or the
 * clock: the contract gives them no default (Q5). The frame's launch city, phone numbers and cell
 * are not part of this operation: cities are added on the market's "Cities and zones" tab and the
 * phone format is its `phone` settings section (the cell is P1.Y4's).
 */
export function NewMarketDialog({
  locale,
  reference,
  action,
}: {
  locale: Locale;
  reference: { readonly currencies: readonly Currency[]; readonly languages: readonly Language[] } | null;
  action: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const dialog = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const zonesId = useId();
  return (
    <>
      <button type="button" className={`text-label-l ${styles.button}`} onClick={() => dialog.current?.showModal()}>
        <Icon name="plus-on-brand" size="md" />
        {t("newMarket.open")}
      </button>
      <dialog ref={dialog} className={styles.dialog} aria-labelledby={titleId}>
        <div className={styles.dialogHead}>
          <div>
            <h2 id={titleId} className="text-title-m">
              {t("newMarket.title")}
            </h2>
            <p className={`text-body-s ${styles.secondary}`}>{t("newMarket.subtitle")}</p>
          </div>
          <button type="button" className={`text-label-m ${styles.linkButton}`} onClick={() => dialog.current?.close()}>
            {t("newMarket.close")}
          </button>
        </div>
        {reference === null ? (
          <Banner tone="error" role="alert" title={t("newMarket.referenceTitle")}>
            <p>{t("newMarket.referenceBody")}</p>
          </Banner>
        ) : (
          <ActionForm locale={locale} action={action} hidden={{}}>
            {({ pending, outcome }) => {
              const errors = errorsOf(outcome);
              return (
                <>
                  <div className={styles.fieldGrid}>
                    <TextField locale={locale} name="name" label={t("newMarket.name")} hint={t("newMarket.nameHint")} errors={errors} pointer="/general/name" required maxLength={100} />
                    <TextField locale={locale} name="code" label={t("newMarket.code")} hint={t("newMarket.codeHint")} errors={errors} required maxLength={2} />
                  </div>
                  <div className={styles.fieldGrid}>
                    <Select
                      locale={locale}
                      name="defaultCurrency"
                      label={t("newMarket.currency")}
                      hint={t("newMarket.currencyHint")}
                      errors={errors}
                      pointer="/general/defaultCurrency"
                      options={reference.currencies.map((currency) => ({ value: currency.code, label: t("newMarket.currencyOption", { code: currency.code, name: currency.name, exponent: currency.exponent }) }))}
                    />
                    <Select
                      locale={locale}
                      name="currencyDisplay"
                      label={t("newMarket.currencyDisplay")}
                      errors={errors}
                      pointer="/general/currencyDisplay"
                      options={CURRENCY_DISPLAYS.map((value) => ({ value, label: t("newMarket.currencyDisplayOption", { value }) }))}
                    />
                  </div>
                  <div className={styles.fieldGrid}>
                    <Select
                      locale={locale}
                      name="roundingMode"
                      label={t("newMarket.roundingMode")}
                      hint={t("newMarket.roundingHint")}
                      errors={errors}
                      pointer="/general/customerRounding/mode"
                      options={ROUNDING_MODES.map((value) => ({ value, label: t("newMarket.roundingModeOption", { value }) }))}
                    />
                    <TextField
                      locale={locale}
                      name="roundingIncrement"
                      label={t("newMarket.roundingIncrement")}
                      hint={t("newMarket.roundingIncrementHint")}
                      errors={errors}
                      pointer="/general/customerRounding/increment"
                      required
                      maxLength={20}
                    />
                  </div>
                  <TextField locale={locale} name="timeZone" label={t("newMarket.timeZone")} hint={t("newMarket.timeZoneHint")} errors={errors} pointer="/general/timeZone" required maxLength={64} list={zonesId} />
                  <datalist id={zonesId}>
                    {timeZones().map((zone) => (
                      <option key={zone} value={zone} />
                    ))}
                  </datalist>
                  <Choices
                    locale={locale}
                    legend={t("newMarket.languages")}
                    name="languages"
                    errors={errors}
                    pointer="/general/languages"
                    options={reference.languages.map((language) => ({ value: language.code, label: t("newMarket.languageOption", { code: language.code, name: language.name }) }))}
                  />
                  <Select
                    locale={locale}
                    name="defaultLanguage"
                    label={t("newMarket.defaultLanguage")}
                    hint={t("newMarket.defaultLanguageHint")}
                    errors={errors}
                    pointer="/general/defaultLanguage"
                    options={reference.languages.map((language) => ({ value: language.code, label: t("newMarket.languageOption", { code: language.code, name: language.name }) }))}
                  />
                  <Choices
                    locale={locale}
                    legend={t("newMarket.calendars")}
                    name="calendars"
                    errors={errors}
                    pointer="/general/calendarDisplay"
                    options={CALENDARS.map((value) => ({ value, label: t("newMarket.calendarOption", { value }) }))}
                  />
                  <Checkbox name="gregorianAlongside" label={t("newMarket.gregorianAlongside")} />
                  <div className={styles.fieldGrid}>
                    <Choices
                      locale={locale}
                      legend={t("newMarket.conventions")}
                      name="conventions"
                      errors={errors}
                      pointer="/general/timeOfDay/conventions"
                      options={TIME_CONVENTIONS.map((value) => ({ value, label: t("newMarket.conventionOption", { value }) }))}
                    />
                    <Select
                      locale={locale}
                      name="clock"
                      label={t("newMarket.clock")}
                      errors={errors}
                      pointer="/general/timeOfDay/clock"
                      options={CLOCKS.map((value) => ({ value, label: t("newMarket.clockOption", { value }) }))}
                    />
                  </div>
                  <Banner tone="info" title={t("newMarket.draftTitle")}>
                    <p>{t("newMarket.draftBody")}</p>
                  </Banner>
                  <div className={styles.buttonRow}>
                    <button type="button" className={`text-label-l ${styles.buttonSecondary}`} onClick={() => dialog.current?.close()}>
                      {t("newMarket.cancel")}
                    </button>
                    <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
                      {t("newMarket.submit")}
                    </button>
                  </div>
                </>
              );
            }}
          </ActionForm>
        )}
      </dialog>
    </>
  );
}
