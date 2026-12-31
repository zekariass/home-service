import type { Locale } from "@home-service/i18n/website";

import type { SavedAddress } from "@/lib/api/customer";
import type { AddressField, AddressSchema, City, SubCity } from "@/lib/api/markets";
import { localizedName } from "@/lib/api/names";

/** An address field as the form shows it: the schema's field with its label in the page's language. */
export interface AddressFieldModel {
  readonly key: string;
  readonly inputType: AddressField["inputType"];
  readonly required: boolean;
  readonly maxLength: number | null;
  readonly label: string;
}

export interface PlaceOption {
  readonly id: string;
  readonly name: string;
}

export interface SubCityOption extends PlaceOption {
  readonly cityId: string;
}

export interface AddressFormModel {
  readonly fields: readonly AddressFieldModel[];
  readonly cities: readonly PlaceOption[];
  readonly subCities: readonly SubCityOption[];
}

export function addressFormModel(
  locale: Locale,
  schema: AddressSchema,
  cities: readonly City[] | null,
  subCities: ReadonlyMap<string, readonly SubCity[]>,
): AddressFormModel {
  return {
    fields: schema.fields.map((field) => ({
      key: field.key,
      inputType: field.inputType,
      required: field.required,
      maxLength: field.maxLength ?? null,
      label: localizedName(field.labels, locale, field.key),
    })),
    cities: (cities ?? []).map((city) => ({ id: city.id, name: localizedName(city.names, locale, city.name) })),
    subCities: (cities ?? []).flatMap((city) =>
      (subCities.get(city.id) ?? []).map((subCity) => ({ cityId: city.id, id: subCity.id, name: localizedName(subCity.names, locale, subCity.name) })),
    ),
  };
}

/**
 * The address in one line, in the schema's order: the names of its city and sub-city and its text
 * values (the pin is shown on its own).
 */
export function addressSummary(address: Pick<SavedAddress, "values">, model: AddressFormModel): string {
  return model.fields
    .flatMap((field) => {
      const value = address.values[field.key];
      if (value === undefined || value === "" || field.inputType === "LOCATION") return [];
      if (field.inputType === "CITY") return model.cities.filter((city) => city.id === value).map((city) => city.name);
      if (field.inputType === "SUB_CITY") return model.subCities.filter((subCity) => subCity.id === value).map((subCity) => subCity.name);
      return [value];
    })
    .join(", ");
}
