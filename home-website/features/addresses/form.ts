import type { ApiProblem, InputError } from "@/lib/api/http";
import { PROBLEM_TYPES } from "@/lib/api/http";
import type { AddressField, City, SubCity } from "@/lib/api/markets";

/*
 * The saved-address form (customer.yaml SavedAddressInput, markets.yaml AddressSchema). Its fields
 * are the market's address schema, in its order: the map pin (LOCATION), the city and sub-city
 * (IDs from the markets API) and free text (woreda, landmark, …). Pure functions, so the parsing and
 * the error mapping are tested without a server. Every value is personal data: never logged.
 *
 * Input names: `label`, `isDefault`, `pin.latitude` and `pin.longitude` for the LOCATION field,
 * `value.<key>` for the others. Field errors are keyed by input name, and the pin's by `location`.
 */

export type AddressFieldErrorCode = "required" | "tooLong" | "unknownCity" | "unknownSubCity" | "invalidLocation" | "invalid";

export type AddressFormError =
  | "invalid"
  | "tooManyAddresses"
  | "defaultRequired"
  | "conflict"
  | "inProgress"
  | "tooManyChanges"
  | "notFound"
  | "sessionEnded"
  | "unavailable"
  | "generic";

export interface AddressFormState {
  readonly error: AddressFormError | null;
  readonly fieldErrors: Readonly<Record<string, AddressFieldErrorCode>>;
  /** The submitted inputs, by name, so the form keeps them after an error. */
  readonly inputs: Readonly<Record<string, string>>;
  readonly minutes: number | null;
  readonly reference: string | null;
  /** A new Idempotency-Key when the last one may not be sent again with other values. */
  readonly idempotencyKey: string | null;
}

export const IDLE_ADDRESS_FORM: AddressFormState = { error: null, fieldErrors: {}, inputs: {}, minutes: null, reference: null, idempotencyKey: null };

export const LABEL_MAX_LENGTH = 40;
export const LOCATION_ERROR_KEY = "location";
export const LATITUDE_INPUT = "pin.latitude";
export const LONGITUDE_INPUT = "pin.longitude";

export const inputNameOf = (field: Pick<AddressField, "key">) => `value.${field.key}`;
export const errorKeyOf = (field: Pick<AddressField, "key" | "inputType">) => (field.inputType === "LOCATION" ? LOCATION_ERROR_KEY : inputNameOf(field));

const DEGREES = /^-?[0-9]{1,3}(\.[0-9]{1,12})?$/;

/**
 * A pin from the two coordinates, as `latitude,longitude` (WGS 84 decimal degrees), or null when
 * either is not a number in range.
 * OPEN-QUESTION (P1.W0-C Q3, pin precision): the contract's placeholder stores the pin as given,
 * unrounded; the website sends what the customer entered or what the browser's location gave.
 */
export function pinValue(latitude: string, longitude: string): string | null {
  const lat = latitude.trim();
  const lng = longitude.trim();
  if (!DEGREES.test(lat) || !DEGREES.test(lng)) return null;
  const a = Number(lat);
  const b = Number(lng);
  if (a < -90 || a > 90 || b < -180 || b > 180) return null;
  return `${lat},${lng}`;
}

/** The two coordinates of a stored pin, for the form. */
export function pinParts(value: string | undefined): { latitude: string; longitude: string } {
  const [latitude = "", longitude = ""] = (value ?? "").split(",");
  return { latitude: latitude.trim(), longitude: longitude.trim() };
}

export interface ParsedAddress {
  readonly label: string;
  readonly values: Record<string, string>;
  readonly isDefault: boolean;
  readonly fieldErrors: Record<string, AddressFieldErrorCode>;
}

/**
 * Reads the form against the market's schema. The API validates again; this only catches what the
 * schema states (required, maximum length, city and sub-city of the market, a pin in range).
 */
export function parseAddressForm(
  read: (name: string) => string,
  fields: readonly AddressField[],
  cities: readonly City[] | null,
  subCitiesOfCity: (cityId: string) => readonly SubCity[] | null,
): ParsedAddress {
  const fieldErrors: Record<string, AddressFieldErrorCode> = {};
  const values: Record<string, string> = {};

  const label = read("label").trim();
  if (label.length === 0) fieldErrors.label = "required";
  else if (label.length > LABEL_MAX_LENGTH) fieldErrors.label = "tooLong";

  const cityField = fields.find((field) => field.inputType === "CITY");
  const chosenCity = cityField === undefined ? "" : read(inputNameOf(cityField)).trim();

  for (const field of fields) {
    const key = errorKeyOf(field);
    if (field.inputType === "LOCATION") {
      const latitude = read(LATITUDE_INPUT);
      const longitude = read(LONGITUDE_INPUT);
      if (latitude.trim() === "" && longitude.trim() === "") {
        if (field.required) fieldErrors[key] = "required";
        continue;
      }
      const pin = pinValue(latitude, longitude);
      if (pin === null) fieldErrors[key] = "invalidLocation";
      else values[field.key] = pin;
      continue;
    }
    const value = read(inputNameOf(field)).trim();
    if (value === "") {
      if (field.required) fieldErrors[key] = "required";
      continue;
    }
    if (field.inputType === "CITY") {
      if (cities !== null && !cities.some((city) => city.id === value)) fieldErrors[key] = "unknownCity";
    } else if (field.inputType === "SUB_CITY") {
      const known = chosenCity === "" ? null : subCitiesOfCity(chosenCity);
      if (known !== null && !known.some((subCity) => subCity.id === value)) fieldErrors[key] = "unknownSubCity";
    } else if (field.maxLength !== null && field.maxLength !== undefined && value.length > field.maxLength) {
      fieldErrors[key] = "tooLong";
    }
    values[field.key] = value;
  }

  return { label, values, isDefault: read("isDefault") === "on", fieldErrors };
}

const FIELD_CODES: Readonly<Record<string, AddressFieldErrorCode>> = {
  required: "required",
  too_long: "tooLong",
  max_length: "tooLong",
  unknown_city: "unknownCity",
  unknown_sub_city: "unknownSubCity",
  out_of_range: "invalidLocation",
  invalid_location: "invalidLocation",
};

/** The 422 errors of the API, by input name (field errors) or as one form error. */
export function apiInputErrors(errors: readonly InputError[], fields: readonly AddressField[]): { fieldErrors: Record<string, AddressFieldErrorCode>; error: AddressFormError } {
  const fieldErrors: Record<string, AddressFieldErrorCode> = {};
  let error: AddressFormError = "invalid";
  for (const { pointer, code } of errors) {
    if (code === "too_many_addresses") error = "tooManyAddresses";
    else if (code === "default_required") error = "defaultRequired";
    else if (pointer === "/label") fieldErrors.label = FIELD_CODES[code] ?? "invalid";
    else if (pointer.startsWith("/values/")) {
      const key = pointer.slice("/values/".length);
      const field = fields.find((candidate) => candidate.key === key);
      const name = field === undefined ? `value.${key}` : errorKeyOf(field);
      fieldErrors[name] = field?.inputType === "LOCATION" && code !== "required" ? "invalidLocation" : (FIELD_CODES[code] ?? "invalid");
    }
  }
  return { fieldErrors, error };
}

/** What a failed address write shows. `newKey` is called when the key must not be reused. */
export function addressWriteFailure(
  problem: ApiProblem,
  fields: readonly AddressField[],
  inputs: Record<string, string>,
  newKey: () => string,
): AddressFormState {
  const base: AddressFormState = { ...IDLE_ADDRESS_FORM, inputs, reference: problem.correlationId };
  switch (problem.status) {
    case 401:
      return { ...base, error: "sessionEnded" };
    case 404:
      return { ...base, error: "notFound" };
    case 409:
      if (problem.type === PROBLEM_TYPES.idempotencyInProgress) return { ...base, error: "inProgress" };
      return { ...base, error: "conflict", idempotencyKey: newKey() };
    case 422: {
      if (problem.type === PROBLEM_TYPES.idempotencyKeyReused) return { ...base, error: "generic", idempotencyKey: newKey() };
      const mapped = apiInputErrors(problem.errors, fields);
      return { ...base, error: mapped.error, fieldErrors: mapped.fieldErrors, reference: null, idempotencyKey: newKey() };
    }
    case 429:
      return { ...base, error: "tooManyChanges", minutes: problem.retryAfterSeconds === null ? null : Math.max(1, Math.ceil(problem.retryAfterSeconds / 60)) };
    case 503:
    case null:
      return { ...base, error: "unavailable" };
    default:
      return { ...base, error: "generic" };
  }
}
