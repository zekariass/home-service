// Public reference data of the build's market, from the markets and catalogue modules'
// published endpoints (contracts/openapi/modules/markets.yaml and catalogue.yaml), cached for
// offline use. Nothing here is hard-coded: the cities, the currency and the service categories
// all come from the API (or the contract mock, `npm run contract:mock`).
import type { Schema } from '@home-service/api-client';
import type { Locale } from '@home-service/i18n/mobile';
import { useCallback } from 'react';

import type { ApiClient } from '@/api/client';
import { ApiNotConfiguredError, useCachedResource, type ResourceState } from '@/cache/cached-resource';
import type { CachedResource } from '@/cache/offline-cache';
import { useNetworkStatus } from '@/network/network-status';
import { useMarketCode, useServices } from '@/services/app-services';

export type Market = Schema<'Market'>;
export type City = Schema<'City'>;
export type CityList = Schema<'CityList'>;
export type Category = Schema<'Category'>;
export type CategoryList = Schema<'CategoryList'>;
export type SubCity = Schema<'SubCity'>;
export type SubCityList = Schema<'SubCityList'>;
export type AddressSchema = Schema<'AddressSchema'>;
export type AddressField = Schema<'AddressField'>;
export type ServiceSummary = Schema<'ServiceSummary'>;
export type ServiceSummaryList = Schema<'ServiceSummaryList'>;
export type PaymentMethod = Schema<'PaymentMethod'>;
export type PaymentMethodList = Schema<'PaymentMethodList'>;

/** Public reference data that rarely changes. An engineering choice, not a product rule. */
const REFERENCE_DATA_MAX_AGE_MS = 30 * 24 * 60 * 60 * 1000;

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null;
const isString = (value: unknown): value is string => typeof value === 'string';

function isMarket(value: unknown): value is Market {
  return isObject(value) && isString(value.code) && isString(value.name) && isObject(value.defaultCurrency) && isString(value.defaultCurrency.code);
}

function isCityList(value: unknown): value is CityList {
  return (
    isObject(value) &&
    Array.isArray(value.items) &&
    value.items.every((city) => isObject(city) && isString(city.id) && isString(city.name) && Array.isArray(city.names))
  );
}

function isCategoryList(value: unknown): value is CategoryList {
  return (
    isObject(value) &&
    Array.isArray(value.items) &&
    value.items.every(
      (category) => isObject(category) && isString(category.code) && typeof category.illustrative === 'boolean' && Array.isArray(category.texts),
    )
  );
}

function isSubCityList(value: unknown): value is SubCityList {
  return (
    isObject(value) &&
    Array.isArray(value.items) &&
    value.items.every((subCity) => isObject(subCity) && isString(subCity.id) && isString(subCity.name) && Array.isArray(subCity.names))
  );
}

function isServiceList(value: unknown): value is ServiceSummaryList {
  return (
    isObject(value) &&
    Array.isArray(value.items) &&
    value.items.every((service) => isObject(service) && isString(service.code) && typeof service.illustrative === 'boolean' && Array.isArray(service.texts))
  );
}

function isPaymentMethodList(value: unknown): value is PaymentMethodList {
  return (
    isObject(value) &&
    Array.isArray(value.items) &&
    value.items.every((method) => isObject(method) && isString(method.code) && isString(method.group) && Array.isArray(method.names))
  );
}

const INPUT_TYPES = new Set(['LOCATION', 'CITY', 'SUB_CITY', 'TEXT']);

function isAddressSchema(value: unknown): value is AddressSchema {
  return (
    isObject(value) &&
    Array.isArray(value.fields) &&
    value.fields.every(
      (field) =>
        isObject(field) &&
        isString(field.key) &&
        isString(field.inputType) &&
        INPUT_TYPES.has(field.inputType) &&
        typeof field.required === 'boolean' &&
        Array.isArray(field.labels),
    )
  );
}

export const marketResource: CachedResource<Market> = {
  name: 'market',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isMarket(value) ? value : undefined),
};

export const citiesResource: CachedResource<CityList> = {
  name: 'cities',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isCityList(value) ? value : undefined),
};

export const categoriesResource: CachedResource<CategoryList> = {
  name: 'catalogueCategories',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isCategoryList(value) ? value : undefined),
};

export const subCitiesResource: CachedResource<SubCityList> = {
  name: 'subCities',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isSubCityList(value) ? value : undefined),
};

export const addressSchemaResource: CachedResource<AddressSchema> = {
  name: 'addressSchema',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isAddressSchema(value) ? value : undefined),
};

/** The market's active services (P1.M4: the names of what an order or a visit is for). */
export const servicesResource: CachedResource<ServiceSummaryList> = {
  name: 'catalogueServices',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isServiceList(value) ? value : undefined),
};

/** The market's payment methods (P1.M4: the method's name on a receipt). */
export const paymentMethodsResource: CachedResource<PaymentMethodList> = {
  name: 'paymentMethods',
  version: 1,
  maxAgeMs: REFERENCE_DATA_MAX_AGE_MS,
  parse: (value) => (isPaymentMethodList(value) ? value : undefined),
};

export function fetchServices(api: ApiClient, code: string, signal?: AbortSignal): Promise<ServiceSummaryList> {
  return api.get('/api/v1/markets/{code}/catalogue/services', { pathParams: { code }, signal });
}

export function fetchPaymentMethods(api: ApiClient, code: string, signal?: AbortSignal): Promise<PaymentMethodList> {
  return api.get('/api/v1/markets/{code}/payment-methods', { pathParams: { code }, signal });
}

export function fetchAddressSchema(api: ApiClient, code: string, signal?: AbortSignal): Promise<AddressSchema> {
  return api.get('/api/v1/markets/{code}/address-schema', { pathParams: { code }, signal });
}

export function fetchSubCities(api: ApiClient, code: string, cityId: string, signal?: AbortSignal): Promise<SubCityList> {
  return api.get('/api/v1/markets/{code}/cities/{cityId}/sub-cities', { pathParams: { code, cityId }, signal });
}

export function fetchMarket(api: ApiClient, code: string, signal?: AbortSignal): Promise<Market> {
  return api.get('/api/v1/markets/{code}', { pathParams: { code }, signal });
}

export function fetchCities(api: ApiClient, code: string, signal?: AbortSignal): Promise<CityList> {
  return api.get('/api/v1/markets/{code}/cities', { pathParams: { code }, signal });
}

export function fetchCategories(api: ApiClient, code: string, signal?: AbortSignal): Promise<CategoryList> {
  return api.get('/api/v1/markets/{code}/catalogue/categories', { pathParams: { code }, signal });
}

/**
 * The text in the UI language.
 *
 * OPEN-QUESTION: what to show when an item has no text in the UI language (https://github.com/zekariass/home-service/pull/65,
 * "Open questions"; Figma Handoff, "Open questions register", Localisation: "English fallback rule"). Until it is decided, the item's first text (the API orders them by language code)
 * or the given fallback is shown, so the item is never blank.
 */
export function inLocale<T extends { readonly language: string }>(texts: readonly T[], locale: Locale): T | undefined {
  return texts.find((text) => text.language === locale) ?? texts[0];
}

export function cityName(city: City, locale: Locale): string {
  return inLocale(city.names, locale)?.text ?? city.name;
}

export function subCityName(subCity: SubCity, locale: Locale): string {
  return inLocale(subCity.names, locale)?.text ?? subCity.name;
}

/** An address field's label in the UI language (the same fallback as every reference text). */
export function fieldLabel(field: AddressField, locale: Locale): string {
  return inLocale(field.labels, locale)?.text ?? field.key;
}

/** A service's name in the UI language; its code when the catalogue does not list it (any more). */
export function serviceName(services: readonly ServiceSummary[], code: string | undefined, locale: Locale): string | undefined {
  if (code === undefined) {
    return undefined;
  }
  const service = services.find((item) => item.code === code);
  return service === undefined ? code : (inLocale(service.texts, locale)?.name ?? code);
}

/** A payment method's name in the UI language; its code when the market does not list it. */
export function paymentMethodName(methods: readonly PaymentMethod[], code: string, locale: Locale): string {
  const method = methods.find((item) => item.code === code);
  return method === undefined ? code : (inLocale(method.names, locale)?.name ?? code);
}

export function categoryName(category: Category, locale: Locale): string {
  return inLocale(category.texts, locale)?.name ?? category.code;
}

/**
 * Loads one market resource, cache first. The fetch is null (not configured) when the build has
 * no API address or no market.
 */
function useMarketResource<T>(
  resource: CachedResource<T>,
  fetchOne: (api: ApiClient, code: string, signal: AbortSignal) => Promise<T>,
): { readonly state: ResourceState<T>; readonly reload: () => void; readonly configured: boolean } {
  const { api } = useServices();
  const market = useMarketCode();
  const network = useNetworkStatus();
  const configured = api !== null && market !== undefined;
  const fetch = useCallback(
    (signal: AbortSignal) =>
      api === null || market === undefined ? Promise.reject(new ApiNotConfiguredError()) : fetchOne(api, market, signal),
    [api, market, fetchOne],
  );
  const { state, reload } = useCachedResource(resource, market ?? '-', configured ? fetch : null, network);
  return { state, reload, configured };
}

export const useMarket = () => useMarketResource(marketResource, fetchMarket);
export const useAddressSchema = () => useMarketResource(addressSchemaResource, fetchAddressSchema);

/** The sub-cities of one city of the market. Nothing is loaded without a city. */
export function useSubCities(cityId: string | undefined): { readonly state: ResourceState<SubCityList>; readonly reload: () => void } {
  const { api } = useServices();
  const market = useMarketCode();
  const network = useNetworkStatus();
  const configured = api !== null && market !== undefined && cityId !== undefined;
  const fetch = useCallback(
    (signal: AbortSignal) =>
      api === null || market === undefined || cityId === undefined
        ? Promise.reject(new ApiNotConfiguredError())
        : fetchSubCities(api, market, cityId, signal),
    [api, market, cityId],
  );
  return useCachedResource(subCitiesResource, `${market ?? '-'}:${cityId ?? '-'}`, configured ? fetch : null, network);
}
export const useCities = () => useMarketResource(citiesResource, fetchCities);
export const useCategories = () => useMarketResource(categoriesResource, fetchCategories);
export const useServicesCatalogue = () => useMarketResource(servicesResource, fetchServices);
export const usePaymentMethods = () => useMarketResource(paymentMethodsResource, fetchPaymentMethods);
