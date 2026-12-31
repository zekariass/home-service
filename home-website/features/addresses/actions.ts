"use server";

import { isLocale, type Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import { actionAccess } from "@/features/account/access";
import { createMyAddress, deleteMyAddress, updateMyAddress } from "@/lib/api/customer";
import { IDEMPOTENCY_KEY } from "@/lib/api/http";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";

import { addressWriteFailure, IDLE_ADDRESS_FORM, parseAddressForm, type AddressFormState } from "./form";
import { addressReference } from "./reference";
import { sameOriginAction } from "@/lib/security/server-action";

/*
 * Saved addresses (customer.yaml, `x-implementation: planned`: built against the contract and its
 * mock until the customer module implements them). Values are personal data: never logged.
 */

function localeOf(formData: FormData): Locale {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

function reader(formData: FormData) {
  return (name: string) => {
    const value = formData.get(name);
    return typeof value === "string" ? value : "";
  };
}

function inputsOf(formData: FormData): Record<string, string> {
  const inputs: Record<string, string> = {};
  for (const [name, value] of formData.entries()) {
    if (typeof value === "string" && (name === "label" || name === "isDefault" || name.startsWith("value.") || name.startsWith("pin."))) {
      inputs[name] = value.slice(0, 600);
    }
  }
  return inputs;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function lockVersionOf(formData: FormData): number | null {
  const value = formData.get("lockVersion");
  return typeof value === "string" && /^[0-9]{1,15}$/.test(value) ? Number(value) : null;
}

/** Adds an address (no `addressId`) or changes one. */
export const saveAddress = sameOriginAction(async function saveAddress(_previous: AddressFormState, formData: FormData): Promise<AddressFormState> {
  const locale = localeOf(formData);
  const listPath = `/${locale}/account/addresses`;
  const addressId = formData.get("addressId");
  const editing = typeof addressId === "string" && addressId.length > 0;
  const access = await actionAccess(locale, editing ? `${listPath}/${addressId}` : `${listPath}/new`);
  const inputs = inputsOf(formData);
  if (access.kind === "not-configured") return { ...IDLE_ADDRESS_FORM, inputs, error: "unavailable" };

  const reference = await addressReference(access.session.market);
  if (reference === null) return { ...IDLE_ADDRESS_FORM, inputs, error: "unavailable" };
  const parsed = parseAddressForm(reader(formData), reference.schema.fields, reference.cities, (cityId) => reference.subCities.get(cityId) ?? null);
  if (Object.keys(parsed.fieldErrors).length > 0) return { ...IDLE_ADDRESS_FORM, inputs, error: "invalid", fieldErrors: parsed.fieldErrors };

  const newKey = () => crypto.randomUUID();
  let result;
  if (editing) {
    const lockVersion = lockVersionOf(formData);
    if (!UUID.test(addressId) || lockVersion === null) return { ...IDLE_ADDRESS_FORM, inputs, error: "generic" };
    result = await updateMyAddress(access.caller, addressId, {
      lockVersion,
      label: parsed.label,
      values: parsed.values,
      // Only "make default" is sent: an address stops being the default when another one becomes it.
      ...(parsed.isDefault ? { isDefault: true } : {}),
    });
  } else {
    const key = formData.get("idempotencyKey");
    if (typeof key !== "string" || !IDEMPOTENCY_KEY.test(key)) return { ...IDLE_ADDRESS_FORM, inputs, error: "generic", idempotencyKey: newKey() };
    result = await createMyAddress(access.caller, { label: parsed.label, values: parsed.values, ...(parsed.isDefault ? { isDefault: true } : {}) }, key);
  }
  if (!result.ok) return addressWriteFailure(result.problem, reference.schema.fields, inputs, newKey);
  redirect(`${listPath}?status=saved`);
});

/** The list's buttons answer with a status in the URL, shown as a notice. */
function listStatus(locale: Locale, status: string): never {
  redirect(`/${locale}/account/addresses?status=${status}`);
}

function failureStatus(problem: { status: number | null; type: string | null; errors: readonly { code: string }[] }): string {
  if (problem.status === 401) return "session-ended";
  if (problem.status === 404) return "not-found";
  if (problem.status === 409) return "conflict";
  if (problem.status === 422 && problem.errors.some((error) => error.code === "default_required")) return "default-required";
  if (problem.status === 429) return "too-many";
  return "error";
}

export const makeDefaultAddress = sameOriginAction(async function makeDefaultAddress(formData: FormData): Promise<void> {
  const locale = localeOf(formData);
  const access = await actionAccess(locale, `/${locale}/account/addresses`);
  const addressId = formData.get("addressId");
  const lockVersion = lockVersionOf(formData);
  if (access.kind === "not-configured" || typeof addressId !== "string" || !UUID.test(addressId) || lockVersion === null) listStatus(locale, "error");
  const result = await updateMyAddress(access.caller, addressId, { lockVersion, isDefault: true });
  listStatus(locale, result.ok ? "default-changed" : failureStatus(result.problem));
});

export const deleteAddress = sameOriginAction(async function deleteAddress(formData: FormData): Promise<void> {
  const locale = localeOf(formData);
  const access = await actionAccess(locale, `/${locale}/account/addresses`);
  const addressId = formData.get("addressId");
  const lockVersion = lockVersionOf(formData);
  if (access.kind === "not-configured" || typeof addressId !== "string" || !UUID.test(addressId) || lockVersion === null) listStatus(locale, "error");
  const result = await deleteMyAddress(access.caller, addressId, lockVersion);
  listStatus(locale, result.ok ? "deleted" : failureStatus(result.problem));
});
