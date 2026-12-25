// The signed-in customer's profile and saved addresses (contracts/openapi/modules/customer.yaml).
//
// BACKEND: every operation used here is `x-implementation: planned`: the customer module's
// backend is not built yet (customer.yaml header). The app is built against the contract mock
// (`npm run contract:mock`) and the fake backend of the tests (src/test/fake-backend.ts).
//
// Personal data. Profiles and addresses are cached for offline reading as PERSONAL resources
// (`personal: true`): sealed with the account ID, so they never decrypt for another account,
// encrypted with the key in secure storage, and wiped at sign-out with the rest of the cache.
// Names, numbers, labels and address values are never logged or put in an error message.
import type { Schema } from '@home-service/api-client';
import { useCallback } from 'react';

import { ApiNotConfiguredError, useCachedResource, type ResourceState } from '@/cache/cached-resource';
import type { CachedResource } from '@/cache/offline-cache';
import { useNetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';
import { NotSignedInError } from '@/session/access-tokens';
import type { AuthorizedApi } from '@/session/authorized-api';
import { useSession } from '@/session/session-context';

export type CustomerProfile = Schema<'CustomerProfile'>;
export type CustomerProfileChanges = Schema<'CustomerProfileChanges'>;
export type SavedAddress = Schema<'SavedAddress'>;
export type SavedAddressList = Schema<'SavedAddressList'>;
export type SavedAddressInput = Schema<'SavedAddressInput'>;
export type SavedAddressChanges = Schema<'SavedAddressChanges'>;
export type AddressValues = Schema<'AddressValues'>;

/**
 * How long the customer's own data may be shown from the cache.
 * OPEN-QUESTION (P1.M1; customer.yaml Q2, Design §13.1 "retention periods"): how long personal
 * data may stay on the device between sign-ins is a privacy rule the design does not settle.
 * ILLUSTRATIVE placeholder: 7 days. Sign-out always removes it at once.
 */
export const PERSONAL_DATA_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null;
const isString = (value: unknown): value is string => typeof value === 'string';

function isProfile(value: unknown): value is CustomerProfile {
  return (
    isObject(value) &&
    isString(value.id) &&
    isString(value.phoneNumber) &&
    isString(value.language) &&
    isString(value.calendarDisplay) &&
    typeof value.showLocalTime === 'boolean' &&
    typeof value.lockVersion === 'number'
  );
}

function isAddress(value: unknown): value is SavedAddress {
  return (
    isObject(value) &&
    isString(value.id) &&
    isString(value.label) &&
    isObject(value.values) &&
    isObject(value.coverage) &&
    typeof value.isDefault === 'boolean' &&
    typeof value.lockVersion === 'number'
  );
}

export const profileResource: CachedResource<CustomerProfile> = {
  name: 'customerProfile',
  version: 1,
  maxAgeMs: PERSONAL_DATA_MAX_AGE_MS,
  personal: true,
  parse: (value) => (isProfile(value) ? value : undefined),
};

export const addressesResource: CachedResource<SavedAddressList> = {
  name: 'customerAddresses',
  version: 1,
  maxAgeMs: PERSONAL_DATA_MAX_AGE_MS,
  personal: true,
  parse: (value) => (isObject(value) && Array.isArray(value.items) && value.items.every(isAddress) ? (value as SavedAddressList) : undefined),
};

/** One cache entry per account; the account itself is in the payload's associated data. */
export const ME = 'me';

export function fetchProfile(api: AuthorizedApi, signal?: AbortSignal): Promise<CustomerProfile> {
  return api.request<CustomerProfile>('GET', '/api/v1/customer/profile', { signal });
}

export function updateProfile(api: AuthorizedApi, changes: CustomerProfileChanges): Promise<CustomerProfile> {
  return api.request<CustomerProfile>('PATCH', '/api/v1/customer/profile', { body: changes });
}

export function fetchAddresses(api: AuthorizedApi, signal?: AbortSignal): Promise<SavedAddressList> {
  return api.request<SavedAddressList>('GET', '/api/v1/customer/addresses', { signal });
}

/**
 * Saves an address. The idempotency key is made once per address the customer is adding and
 * reused for every try, so a retry on a poor connection never saves it twice.
 */
export function createAddress(api: AuthorizedApi, input: SavedAddressInput, idempotencyKey: string): Promise<SavedAddress> {
  return api.request<SavedAddress>('POST', '/api/v1/customer/addresses', { body: input, idempotencyKey });
}

export function updateAddress(api: AuthorizedApi, addressId: string, changes: SavedAddressChanges): Promise<SavedAddress> {
  return api.request<SavedAddress>('PATCH', '/api/v1/customer/addresses/{addressId}', { pathParams: { addressId }, body: changes });
}

export function deleteAddress(api: AuthorizedApi, address: Pick<SavedAddress, 'id' | 'lockVersion'>): Promise<void> {
  return api.request<void>('DELETE', '/api/v1/customer/addresses/{addressId}', {
    pathParams: { addressId: address.id },
    query: { lockVersion: address.lockVersion },
  });
}

/** A personal resource of the signed-in customer, cache first. Null fetch while signed out. */
function usePersonalResource<T>(
  resource: CachedResource<T>,
  fetchOne: (api: AuthorizedApi, signal: AbortSignal) => Promise<T>,
): { readonly state: ResourceState<T>; readonly reload: () => void } {
  const { authorizedApi } = useServices();
  const { session } = useSession();
  const network = useNetworkStatus();
  const signedIn = session?.kind === 'customer';
  const fetch = useCallback(
    (signal: AbortSignal) =>
      authorizedApi === null ? Promise.reject(new ApiNotConfiguredError()) : signedIn ? fetchOne(authorizedApi, signal) : Promise.reject(new NotSignedInError()),
    [authorizedApi, signedIn, fetchOne],
  );
  // The key names the session's account only through the cache's binding, never in clear.
  return useCachedResource(resource, ME, authorizedApi === null ? null : fetch, network);
}

export const useProfile = () => usePersonalResource(profileResource, fetchProfile);
export const useAddresses = () => usePersonalResource(addressesResource, fetchAddresses);

/** The profile's first name, or undefined. Never logged. */
export function firstNameOf(profile: CustomerProfile | undefined): string | undefined {
  const name = profile?.firstName?.trim();
  return name === undefined || name.length === 0 ? undefined : name;
}
