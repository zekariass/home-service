// Cache-then-network loading: show what is saved at once, refresh it when the network allows,
// and keep showing the saved copy if the refresh fails (Design States page, "Offline: keep
// cached content readable"). Home uses it for the catalogue and cities; P1.M2 to P1.M4 use it
// for services, bookings, visits and receipts (personal ones with `personal: true`).
import { useCallback, useEffect, useState } from 'react';

import type { NetworkStatus } from '@/network/network-status';
import { useServices } from '@/services/app-services';

import type { CachedResource, OfflineCache } from './offline-cache';

export type ResourceState<T> =
  | { readonly status: 'loading' }
  | {
      readonly status: 'ready';
      readonly data: T;
      readonly storedAt: Date;
      /** True while the data shown is the saved copy, not a fresh answer from the API. */
      readonly fromCache: boolean;
      /** Why the refresh failed, when a saved copy is shown instead. */
      readonly refreshError?: unknown;
    }
  | { readonly status: 'error'; readonly error: unknown };

export class ApiNotConfiguredError extends Error {
  constructor() {
    super('The API base URL is not configured (EXPO_PUBLIC_API_BASE_URL).');
    this.name = 'ApiNotConfiguredError';
  }
}

/**
 * Loads one resource: calls `onUpdate` with the saved copy (if any), then with the fresh value
 * or the failure. `fetch` is null when the API is not configured.
 *
 * The request is aborted, and nothing more is shown or saved, when `signal` aborts (the screen
 * went away) or the cache is cleared (sign-out): data loaded for one session never reaches the
 * next one.
 */
export async function loadCachedResource<T>(options: {
  readonly cache: OfflineCache;
  readonly resource: CachedResource<T>;
  readonly key: string;
  readonly fetch: ((signal: AbortSignal) => Promise<T>) | null;
  readonly networkStatus: NetworkStatus;
  readonly now: () => Date;
  readonly onUpdate: (state: ResourceState<T>) => void;
  readonly signal?: AbortSignal;
}): Promise<void> {
  const { cache, resource, key } = options;
  const epoch = cache.epoch;
  const clearSignal = cache.clearSignal;
  const controller = new AbortController();
  const stop = () => controller.abort();
  options.signal?.addEventListener('abort', stop);
  clearSignal.addEventListener('abort', stop);
  if (options.signal?.aborted === true || clearSignal.aborted) {
    controller.abort();
  }
  const onUpdate = (state: ResourceState<T>) => {
    if (!controller.signal.aborted) {
      options.onUpdate(state);
    }
  };
  try {
    let saved = null;
    try {
      saved = await cache.read(resource, key);
    } catch {
      saved = null; // A broken cache must not stop the app from loading fresh data.
    }
    if (controller.signal.aborted) {
      return;
    }
    if (saved !== null) {
      onUpdate({ status: 'ready', data: saved.value, storedAt: saved.storedAt, fromCache: true });
      if (options.networkStatus === 'offline') {
        return; // Nothing to gain from a request; the effect runs again when back online.
      }
    }
    if (options.fetch === null) {
      if (saved === null) {
        onUpdate({ status: 'error', error: new ApiNotConfiguredError() });
      }
      return;
    }
    let value: T;
    try {
      value = await options.fetch(controller.signal);
    } catch (error) {
      onUpdate(
        saved === null
          ? { status: 'error', error }
          : { status: 'ready', data: saved.value, storedAt: saved.storedAt, fromCache: true, refreshError: error },
      );
      return;
    }
    if (controller.signal.aborted) {
      return; // Signed out or gone while the request ran: neither shown nor saved.
    }
    const storedAt = options.now();
    try {
      await cache.write(resource, key, value, { epoch });
    } catch {
      // Not saved for offline use this time; still show it.
    }
    onUpdate({ status: 'ready', data: value, storedAt, fromCache: false });
  } finally {
    options.signal?.removeEventListener('abort', stop);
    clearSignal.removeEventListener('abort', stop);
  }
}

export function useCachedResource<T>(
  resource: CachedResource<T>,
  key: string,
  fetch: ((signal: AbortSignal) => Promise<T>) | null,
  networkStatus: NetworkStatus,
): { readonly state: ResourceState<T>; readonly reload: () => void } {
  const { cache, now } = useServices();
  const [state, setState] = useState<ResourceState<T>>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const reload = useCallback(() => setAttempt((value) => value + 1), []);

  useEffect(() => {
    const controller = new AbortController();
    // The cache's clear signal (sign-out's wipe starting, and ending) stops this load. Without a
    // new one the screen would stay on what it showed, the loading skeleton included: load again,
    // in the new epoch (follow-up of PR #65). The screen going away is not such an abort.
    const clearSignal = cache.clearSignal;
    const onClear = () => {
      if (!controller.signal.aborted) {
        setAttempt((value) => value + 1);
      }
    };
    clearSignal.addEventListener('abort', onClear, { once: true });
    void loadCachedResource({
      cache,
      resource,
      key,
      fetch,
      networkStatus,
      now,
      signal: controller.signal,
      onUpdate: setState,
    });
    return () => {
      clearSignal.removeEventListener('abort', onClear);
      controller.abort();
    };
  }, [cache, resource, key, fetch, networkStatus, now, attempt]);

  return { state, reload };
}
