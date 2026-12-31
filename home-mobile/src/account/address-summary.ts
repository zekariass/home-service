// A saved address in one line for lists: its area (the sub-city, or the city) and its first
// detail (the first text value, in the schema's order: in Ethiopia the woreda or the landmark).
// Read from the market's address schema, so a market with other fields needs no change here.
import type { Locale } from '@home-service/i18n/mobile';

import { cityName, subCityName, type AddressSchema, type City, type SubCity } from '@/markets/reference-data';

import type { SavedAddress } from './customer-account';

export function addressSummary(
  address: Pick<SavedAddress, 'values'>,
  context: {
    readonly schema: AddressSchema | undefined;
    readonly cities: readonly City[];
    readonly subCities: readonly SubCity[];
    readonly locale: Locale;
    /** The translated "{area} · {detail}". */
    readonly join: (area: string, detail: string) => string;
  },
): string | undefined {
  const { schema, cities, subCities, locale, join } = context;
  if (schema === undefined) {
    return undefined;
  }
  const valueOf = (inputType: string) => {
    const field = schema.fields.find((item) => item.inputType === inputType);
    return field === undefined ? undefined : address.values[field.key];
  };
  const subCityId = valueOf('SUB_CITY');
  const cityId = valueOf('CITY');
  const subCity = subCities.find((item) => item.id === subCityId);
  const city = cities.find((item) => item.id === cityId);
  const area = subCity !== undefined ? subCityName(subCity, locale) : city !== undefined ? cityName(city, locale) : undefined;
  const detail = schema.fields
    .filter((field) => field.inputType === 'TEXT')
    .map((field) => address.values[field.key]?.trim())
    .find((value): value is string => value !== undefined && value.length > 0);
  if (area !== undefined && detail !== undefined) {
    return join(area, detail);
  }
  return area ?? detail;
}
