import "server-only";

import type { AddressSchema, City, SubCity } from "@/lib/api/markets";
import { addressSchemaOf, citiesOf, subCitiesOf } from "@/lib/market/server";

/** The market's address form: its schema, cities and each city's sub-cities (cached reference data). */
export interface AddressReference {
  readonly schema: AddressSchema;
  readonly cities: readonly City[] | null;
  readonly subCities: ReadonlyMap<string, readonly SubCity[]>;
}

/** Null when the schema cannot be loaded: without it there is no form. */
export async function addressReference(market: string): Promise<AddressReference | null> {
  const [schema, cities] = await Promise.all([addressSchemaOf(market), citiesOf(market)]);
  if (schema === null) return null;
  const subCities = new Map<string, readonly SubCity[]>();
  if (cities !== null && schema.fields.some((field) => field.inputType === "SUB_CITY")) {
    const lists = await Promise.all(cities.map((city) => subCitiesOf(market, city.id)));
    cities.forEach((city, index) => {
      const list = lists[index];
      if (list !== null && list !== undefined) subCities.set(city.id, list);
    });
  }
  return { schema, cities, subCities };
}
