// Public reference data of the build's market, from the markets and catalogue modules'
// published endpoints (contracts/openapi/modules/markets.yaml and catalogue.yaml), cached for
// offline use. Nothing here is hard-coded: the cities, the currency and the service categories
// all come from the API (or the contract mock, `npm run contract:mock`).
import type { Schema } from '@home-service/api-client';
import type { Locale } from '@home-service/i18n';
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
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/65, "Open questions"; Figma Handoff, "Open questions register",
 * Localisation: "English fallback rule"): what to show when an item has no text in the UI
 * language. Until it is decided, the item's first text (the API orders them by language code)
 * or the given fallback is shown, so the item is never blank.
 */
export function inLocale<T extends { readonly language: string }>(texts: readonly T[], locale: Locale): T | undefined {
  return texts.find((text) => text.language === locale) ?? texts[0];
}

export function cityName(city: City, locale: Locale): string {
  return inLocale(city.names, locale)?.text ?? city.name;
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
export const useCities = () => useMarketResource(citiesResource, fetchCities);
export const useCategories = () => useMarketResource(categoriesResource, fetchCategories);
