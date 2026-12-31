import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Chip, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { SessionEnded } from "@/features/account/AccountStates";
import type { SavedAddress } from "@/lib/api/customer";

import { deleteAddress, makeDefaultAddress } from "./actions";
import { pinParts } from "./form";
import { addressSummary, type AddressFormModel } from "./model";

/** The result of the list's last action, from `?status=` (actions.ts). */
export type AddressListStatus =
  | "saved"
  | "deleted"
  | "default-changed"
  | "conflict"
  | "not-found"
  | "default-required"
  | "too-many"
  | "session-ended"
  | "error";

const STATUSES: readonly AddressListStatus[] = ["saved", "deleted", "default-changed", "conflict", "not-found", "default-required", "too-many", "session-ended", "error"];

export function addressListStatus(value: unknown): AddressListStatus | null {
  return STATUSES.find((status) => status === value) ?? null;
}

function StatusNotice({ locale, status }: { locale: Locale; status: AddressListStatus }) {
  const t = createTranslator(locale, "websiteAccount");
  const shell = createTranslator(locale, "websiteShell");
  switch (status) {
    case "saved":
      return <Notice tone="success" role="status">{t("addresses.saved")}</Notice>;
    case "deleted":
      return <Notice tone="success" role="status">{t("addresses.deleted")}</Notice>;
    case "default-changed":
      return <Notice tone="success" role="status">{t("addresses.defaultChanged")}</Notice>;
    case "conflict":
      return <Notice tone="danger" role="alert">{t("errors.conflict")}</Notice>;
    case "not-found":
      return <Notice tone="danger" role="alert">{t("errors.notFound")}</Notice>;
    case "default-required":
      return <Notice tone="danger" role="alert">{t("errors.defaultRequired")}</Notice>;
    case "too-many":
      return <Notice tone="danger" role="alert">{t("errors.tooManyChangesLater")}</Notice>;
    case "session-ended":
      return null;
    case "error":
      return <Notice tone="danger" role="alert">{shell("states.errorBody")}</Notice>;
  }
}

/** Figma "06 Address / Saved addresses" (25:1548), in the website's account layout. */
export function AddressListView({
  locale,
  addresses,
  model,
  status,
}: {
  locale: Locale;
  addresses: readonly SavedAddress[];
  model: AddressFormModel | null;
  status: AddressListStatus | null;
}) {
  const t = createTranslator(locale, "websiteAccount");
  if (status === "session-ended") return <SessionEnded locale={locale} returnTo={`/${locale}/account/addresses`} />;
  const locationKey = model?.fields.find((field) => field.inputType === "LOCATION")?.key ?? "location";
  const sorted = [...addresses].sort((a, b) => Number(b.isDefault) - Number(a.isDefault));
  return (
    <>
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{t("addresses.title")}</h1>
        <Link href={`/${locale}/account/addresses/new`} className={buttonClass("primary")}>
          {t("addresses.add")}
        </Link>
      </div>
      {status !== null && <StatusNotice locale={locale} status={status} />}
      {sorted.length === 0 ? (
        <section className={ui.card} aria-labelledby="addresses-empty">
          <h2 id="addresses-empty" className="text-title-s">
            {t("addresses.emptyTitle")}
          </h2>
          <p className={`text-body-m ${styles.secondary}`}>{t("addresses.emptyBody")}</p>
        </section>
      ) : (
        <ul className={styles.list} aria-label={t("addresses.title")}>
          {sorted.map((address) => {
            const pin = pinParts(address.values[locationKey]);
            const summary = model === null ? "" : addressSummary(address, model);
            return (
              <li key={address.id} className={ui.card}>
                <div className={styles.cardBody}>
                  <div className={styles.cardHead}>
                    <h2 className="text-title-s">{address.label}</h2>
                    {address.isDefault && (
                      <Chip tone="brand" icon="check">
                        {t("addresses.default")}
                      </Chip>
                    )}
                    {address.coverage.covered ? (
                      <Chip tone="success" icon="check">
                        {t("addresses.covered")}
                      </Chip>
                    ) : (
                      <Chip tone="warning" icon="info">
                        {t("addresses.notCovered")}
                      </Chip>
                    )}
                  </div>
                  {summary !== "" && <p className="text-body-m">{summary}</p>}
                  {pin.latitude !== "" && (
                    <p className={`text-body-s ${styles.secondary}`}>{t("addresses.pinAt", { latitude: pin.latitude, longitude: pin.longitude })}</p>
                  )}
                </div>
                <div className={styles.actions}>
                  <Link href={`/${locale}/account/addresses/${address.id}`} className={buttonClass("secondary")} aria-label={t("addresses.editNamed", { label: address.label })}>
                    {t("addresses.edit")}
                  </Link>
                  {!address.isDefault && (
                    <form action={makeDefaultAddress}>
                      <input type="hidden" name="locale" value={locale} />
                      <input type="hidden" name="addressId" value={address.id} />
                      <input type="hidden" name="lockVersion" value={address.lockVersion} />
                      <button type="submit" className={buttonClass("tertiary")}>
                        {t("addresses.makeDefault")}
                      </button>
                    </form>
                  )}
                  <details className={styles.confirm}>
                    <summary className={buttonClass("tertiary")} aria-label={t("addresses.deleteNamed", { label: address.label })}>
                      {t("addresses.delete")}
                    </summary>
                    <form action={deleteAddress} className={styles.stack}>
                      <input type="hidden" name="locale" value={locale} />
                      <input type="hidden" name="addressId" value={address.id} />
                      <input type="hidden" name="lockVersion" value={address.lockVersion} />
                      <p className="text-body-m">{t("addresses.deleteConfirm")}</p>
                      <button type="submit" className={buttonClass("danger")}>
                        {t("addresses.deleteConfirmButton")}
                      </button>
                    </form>
                  </details>
                </div>
              </li>
            );
          })}
        </ul>
      )}
    </>
  );
}
