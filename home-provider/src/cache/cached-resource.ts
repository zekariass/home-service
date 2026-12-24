// Cache-then-network loading: show what is saved at once, refresh it when the network allows,
// and keep showing the saved copy if the refresh fails (Design States page, "Offline: keep
// cached content readable"). P1.K1 uses this for job details.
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
 */
export async function loadCachedResource<T>(options: {
  readonly cache: OfflineCache;
  readonly resource: CachedResource<T>;
  readonly key: string;
  readonly fetch: (() => Promise<T>) | null;
  readonly networkStatus: NetworkStatus;
  readonly now: () => Date;
  readonly onUpdate: (state: ResourceState<T>) => void;
}): Promise<void> {
  const { cache, resource, key, onUpdate } = options;
  let saved = null;
  try {
    saved = await cache.read(resource, key);
  } catch {
    saved = null; // A broken cache must not stop the app from loading fresh data.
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
  try {
    const value = await options.fetch();
    const storedAt = options.now();
    try {
      await cache.write(resource, key, value);
    } catch {
      // Not saved for offline use this time; still show it.
    }
    onUpdate({ status: 'ready', data: value, storedAt, fromCache: false });
  } catch (error) {
    onUpdate(
      saved === null
        ? { status: 'error', error }
        : { status: 'ready', data: saved.value, storedAt: saved.storedAt, fromCache: true, refreshError: error },
    );
  }
}

export function useCachedResource<T>(
  resource: CachedResource<T>,
  key: string,
  fetch: (() => Promise<T>) | null,
  networkStatus: NetworkStatus,
): { readonly state: ResourceState<T>; readonly reload: () => void } {
  const { cache, now } = useServices();
  const [state, setState] = useState<ResourceState<T>>({ status: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const reload = useCallback(() => setAttempt((value) => value + 1), []);

  useEffect(() => {
    let active = true;
    void loadCachedResource({
      cache,
      resource,
      key,
      fetch,
      networkStatus,
      now,
      onUpdate: (next) => {
        if (active) {
          setState(next);
        }
      },
    });
    return () => {
      active = false;
    };
  }, [cache, resource, key, fetch, networkStatus, now, attempt]);

  return { state, reload };
}
