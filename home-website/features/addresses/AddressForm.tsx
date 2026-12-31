"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import { useActionState } from "react";

import { signInAgain } from "@/app/actions";
import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";

import { saveAddress } from "./actions";
import { errorKeyOf, IDLE_ADDRESS_FORM, inputNameOf, LABEL_MAX_LENGTH, pinParts, type AddressFieldErrorCode, type AddressFormState } from "./form";
import type { AddressFormModel } from "./model";
import { PinPicker } from "./PinPicker";

const FIELD_MESSAGES = {
  required: "errors.required",
  tooLong: "errors.tooLong",
  unknownCity: "errors.unknownCity",
  unknownSubCity: "errors.unknownSubCity",
  invalidLocation: "errors.invalidLocation",
  invalid: "errors.invalid",
} as const satisfies Record<AddressFieldErrorCode, string>;

export interface EditedAddress {
  readonly id: string;
  readonly lockVersion: number;
  readonly label: string;
  readonly values: Readonly<Record<string, string>>;
  readonly isDefault: boolean;
}

/**
 * Add or edit a saved address (Figma "06 Address / Details", 25:1398, in the website's layout):
 * the market's address fields in the schema's order, then the address's name and "make default".
 * A new address carries an Idempotency-Key chosen when the page was rendered, so a repeated submit
 * (a double click, a retry after a lost answer) creates it once.
 */
export function AddressForm({
  locale,
  model,
  address,
  idempotencyKey,
}: {
  locale: Locale;
  model: AddressFormModel;
  address: EditedAddress | null;
  idempotencyKey: string | null;
}) {
  const t = createTranslator(locale, "websiteAccount");
  const [state, dispatch, pending] = useActionState<AddressFormState, FormData>(saveAddress, IDLE_ADDRESS_FORM);
  const submitted = Object.keys(state.inputs).length > 0;
  const valueOf = (name: string, stored: string | undefined) => (submitted ? (state.inputs[name] ?? "") : (stored ?? ""));
  const errorOf = (key: string) => {
    const code = state.fieldErrors[key];
    return code === undefined ? null : t(FIELD_MESSAGES[code]);
  };
  const key = state.idempotencyKey ?? idempotencyKey;
  const cityField = model.fields.find((field) => field.inputType === "CITY");
  const isDefaultChecked = submitted ? state.inputs.isDefault === "on" : false;

  return (
    <form action={dispatch} className={styles.form} noValidate>
      <input type="hidden" name="locale" value={locale} />
      {address !== null ? (
        <>
          <input type="hidden" name="addressId" value={address.id} />
          <input type="hidden" name="lockVersion" value={address.lockVersion} />
        </>
      ) : (
        key !== null && <input type="hidden" name="idempotencyKey" value={key} />
      )}

      <FormNotice locale={locale} state={state} />

      {model.fields.map((field) => {
        const errorKey = errorKeyOf(field);
        const error = errorOf(errorKey);
        const label = field.required ? field.label : t("form.optional", { label: field.label });
        const id = `field-${field.key}`;
        const describedBy = error !== null ? `${id}-error` : undefined;
        if (field.inputType === "LOCATION") {
          const stored = pinParts(address?.values[field.key]);
          return (
            <PinPicker
              key={field.key}
              locale={locale}
              label={field.label}
              required={field.required}
              defaultLatitude={valueOf("pin.latitude", stored.latitude)}
              defaultLongitude={valueOf("pin.longitude", stored.longitude)}
              error={error}
            />
          );
        }
        const name = inputNameOf(field);
        const value = valueOf(name, address?.values[field.key]);
        return (
          <div key={field.key} className={ui.field}>
            <label htmlFor={id} className={`text-label-l ${ui.label}`}>
              {label}
            </label>
            {field.inputType === "CITY" ? (
              <select id={id} name={name} defaultValue={value} className={`text-body-l ${ui.input}`} aria-invalid={error !== null} aria-describedby={describedBy} required={field.required}>
                <option value="">{t("form.chooseCity")}</option>
                {model.cities.map((city) => (
                  <option key={city.id} value={city.id}>
                    {city.name}
                  </option>
                ))}
              </select>
            ) : field.inputType === "SUB_CITY" ? (
              // Grouped by city, so the list works without JavaScript; the API checks the pair.
              <select id={id} name={name} defaultValue={value} className={`text-body-l ${ui.input}`} aria-invalid={error !== null} aria-describedby={describedBy} required={field.required}>
                <option value="">{t("form.chooseSubCity")}</option>
                {(cityField === undefined ? [] : model.cities).map((city) => (
                  <optgroup key={city.id} label={city.name}>
                    {model.subCities
                      .filter((subCity) => subCity.cityId === city.id)
                      .map((subCity) => (
                        <option key={subCity.id} value={subCity.id}>
                          {subCity.name}
                        </option>
                      ))}
                  </optgroup>
                ))}
              </select>
            ) : (
              <input
                id={id}
                name={name}
                type="text"
                defaultValue={value}
                maxLength={field.maxLength ?? undefined}
                className={`text-body-l ${ui.input}`}
                aria-invalid={error !== null}
                aria-describedby={describedBy}
                required={field.required}
              />
            )}
            {error !== null && <FieldError id={`${id}-error`}>{error}</FieldError>}
          </div>
        );
      })}

      <div className={ui.field}>
        <label htmlFor="field-label" className={`text-label-l ${ui.label}`}>
          {t("form.label")}
        </label>
        <input
          id="field-label"
          name="label"
          type="text"
          required
          maxLength={LABEL_MAX_LENGTH}
          defaultValue={valueOf("label", address?.label)}
          className={`text-body-l ${ui.input}`}
          aria-invalid={state.fieldErrors.label !== undefined}
          aria-describedby={state.fieldErrors.label !== undefined ? "field-label-hint field-label-error" : "field-label-hint"}
        />
        <p id="field-label-hint" className={`text-body-s ${ui.hint}`}>
          {t("form.labelHint")}
        </p>
        {state.fieldErrors.label !== undefined && <FieldError id="field-label-error">{errorOf("label")}</FieldError>}
      </div>

      {address?.isDefault !== true && (
        <label className={ui.checkboxRow}>
          <input type="checkbox" name="isDefault" defaultChecked={isDefaultChecked} className={ui.checkbox} />
          <span className="text-body-m">{t("form.makeDefault")}</span>
        </label>
      )}

      <div className={styles.actions}>
        <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
          {t("form.save")}
        </button>
        <Link href={`/${locale}/account/addresses`} className={buttonClass("tertiary")}>
          {t("form.cancel")}
        </Link>
      </div>
    </form>
  );
}

function FormNotice({ locale, state }: { locale: Locale; state: AddressFormState }) {
  const t = createTranslator(locale, "websiteAccount");
  const shell = createTranslator(locale, "websiteShell");
  if (state.error === null) return null;
  if (state.error === "sessionEnded") {
    return (
      <Notice tone="warning" title={t("session.expiredTitle")} role="alert">
        <p>{t("session.expired")}</p>
        <button type="submit" formAction={signInAgain} className={buttonClass("secondary")}>
          {t("session.signInAgain")}
        </button>
      </Notice>
    );
  }
  const message =
    state.error === "invalid"
      ? t("form.errorSummary")
      : state.error === "tooManyAddresses"
        ? t("errors.tooManyAddresses")
        : state.error === "defaultRequired"
          ? t("errors.defaultRequired")
          : state.error === "conflict"
            ? t("errors.conflict")
            : state.error === "inProgress"
              ? t("errors.inProgress")
              : state.error === "notFound"
                ? t("errors.notFound")
                : state.error === "tooManyChanges"
                  ? state.minutes === null
                    ? t("errors.tooManyChangesLater")
                    : t("errors.tooManyChanges", { minutes: state.minutes })
                  : shell("states.errorBody");
  return (
    <Notice tone="danger" role="alert">
      <p>{message}</p>
      {state.reference !== null && state.error !== "invalid" && <p>{shell("states.errorReference", { reference: state.reference })}</p>}
    </Notice>
  );
}
