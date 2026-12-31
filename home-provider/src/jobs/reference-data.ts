// Public reference data the job screens need, cached for offline use like the market list
// (markets.ts): the catalogue's service names (catalogue.yaml listCatalogueServices) and the
// market's address fields (markets.yaml getAddressSchema), so a saved job's title and address
// read the same offline. Neither is personal.
import type { Schema } from '@home-service/api-client';
import type { Locale } from '@home-service/i18n/provider';
import { useCallback } from 'react';

import type { ApiClient } from '@/api/client';
import { ApiNotConfiguredError, useCachedResource, type ResourceState } from '@/cache/cached-resource';
import type { CachedResource } from '@/cache/offline-cache';
import { useNetworkStatus } from '@/network/network-status';
import { useMarketCode, useServices } from '@/services/app-services';

export type ServiceSummaryList = Schema<'ServiceSummaryList'>;
export type AddressSchema = Schema<'AddressSchema'>;
export type AddressField = Schema<'AddressField'>;

// Public reference data that rarely changes. An engineering choice, not a product rule.
const REFERENCE_MAX_AGE_MS = 30 * 24 * 60 * 60 * 1000;

export const servicesResource: CachedResource<ServiceSummaryList> = {
  name: 'catalogueServices',
  version: 1,
  maxAgeMs: REFERENCE_MAX_AGE_MS,
  parse: (value) => (Array.isArray((value as ServiceSummaryList | null)?.items) ? (value as ServiceSummaryList) : undefined),
};

export const addressSchemaResource: CachedResource<AddressSchema> = {
  name: 'addressSchema',
  version: 1,
  maxAgeMs: REFERENCE_MAX_AGE_MS,
  parse: (value) => (Array.isArray((value as AddressSchema | null)?.fields) ? (value as AddressSchema) : undefined),
};

/**
 * The text in the UI language, else the first one, so a name is never blank. The same rule as
 * the customer app (OPEN-QUESTION of PR #65: the English fallback rule).
 */
export function inLocale<T extends { readonly language: string }>(texts: readonly T[], locale: Locale): T | undefined {
  return texts.find((text) => text.language === locale) ?? texts[0];
}

/** The service's name in the UI language, or undefined while the catalogue is not loaded. */
export function serviceName(services: ServiceSummaryList | undefined, code: string, locale: Locale): string | undefined {
  const service = services?.items.find((item) => item.code === code);
  return service === undefined ? undefined : inLocale(service.texts, locale)?.name;
}

export function fieldLabel(field: AddressField, locale: Locale): string {
  return inLocale(field.labels, locale)?.text ?? field.key;
}

function useMarketResource<T>(
  resource: CachedResource<T>,
  path: '/api/v1/markets/{code}/catalogue/services' | '/api/v1/markets/{code}/address-schema',
): ResourceState<T> {
  const { api } = useServices();
  const market = useMarketCode();
  const network = useNetworkStatus();
  const fetch = useCallback(
    (signal: AbortSignal) =>
      api === null || market === undefined
        ? Promise.reject(new ApiNotConfiguredError())
        : (api as ApiClient).request<T>('GET', path, { pathParams: { code: market }, signal }),
    [api, market, path],
  );
  return useCachedResource(resource, market ?? '-', api === null || market === undefined ? null : fetch, network).state;
}

export function useServiceList(): ServiceSummaryList | undefined {
  const state = useMarketResource(servicesResource, '/api/v1/markets/{code}/catalogue/services');
  return state.status === 'ready' ? state.data : undefined;
}

export function useAddressSchema(): AddressSchema | undefined {
  const state = useMarketResource(addressSchemaResource, '/api/v1/markets/{code}/address-schema');
  return state.status === 'ready' ? state.data : undefined;
}
