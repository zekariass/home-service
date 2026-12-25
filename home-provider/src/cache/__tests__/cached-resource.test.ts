import { ApiError } from '@/api/client';
import { ApiNotConfiguredError, loadCachedResource, type ResourceState } from '@/cache/cached-resource';
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache, type CachedResource } from '@/cache/offline-cache';
import type { NetworkStatus } from '@/network/network-status';
import { TestCipher } from '@/test/test-services';

const resource: CachedResource<{ readonly n: number }> = { name: 'thing', version: 1, maxAgeMs: 60_000 };
const t0 = new Date('2026-12-24T05:00:00Z');
const t1 = new Date('2026-12-24T05:00:30Z');

async function run(cache: OfflineCache, fetch: ((signal: AbortSignal) => Promise<{ n: number }>) | null, networkStatus: NetworkStatus = 'online') {
  const updates: ResourceState<{ n: number }>[] = [];
  await loadCachedResource({ cache, resource, key: 'k', fetch, networkStatus, now: () => t1, onUpdate: (s) => updates.push(s) });
  return updates;
}

function newCache() {
  return new OfflineCache({ store: new MemoryCacheStore(), cipher: new TestCipher(), now: () => t0 });
}

describe('loadCachedResource', () => {
  it('without a saved copy: loads, saves and shows the fresh value', async () => {
    const cache = newCache();

    const updates = await run(cache, async () => ({ n: 1 }));

    expect(updates).toEqual([{ status: 'ready', data: { n: 1 }, storedAt: t1, fromCache: false }]);
    expect((await cache.read(resource, 'k'))?.value).toEqual({ n: 1 });
  });

  it('shows the saved copy first, then the fresh value', async () => {
    const cache = newCache();
    await cache.write(resource, 'k', { n: 1 });

    const updates = await run(cache, async () => ({ n: 2 }));

    expect(updates).toEqual([
      { status: 'ready', data: { n: 1 }, storedAt: t0, fromCache: true },
      { status: 'ready', data: { n: 2 }, storedAt: t1, fromCache: false },
    ]);
  });

  it('offline with a saved copy: shows it and makes no request', async () => {
    const cache = newCache();
    await cache.write(resource, 'k', { n: 1 });
    const fetch = jest.fn(async () => ({ n: 2 }));

    const updates = await run(cache, fetch, 'offline');

    expect(fetch).not.toHaveBeenCalled();
    expect(updates).toEqual([{ status: 'ready', data: { n: 1 }, storedAt: t0, fromCache: true }]);
  });

  it('keeps showing the saved copy when the refresh fails', async () => {
    const cache = newCache();
    await cache.write(resource, 'k', { n: 1 });
    const failure = new ApiError('network', 'no response');

    const updates = await run(cache, async () => Promise.reject(failure));

    expect(updates.at(-1)).toEqual({ status: 'ready', data: { n: 1 }, storedAt: t0, fromCache: true, refreshError: failure });
  });

  it('reports the failure when there is nothing saved', async () => {
    const failure = new ApiError('timeout', 'slow');

    expect(await run(newCache(), async () => Promise.reject(failure))).toEqual([{ status: 'error', error: failure }]);
  });

  it('reports a missing API address when there is nothing saved', async () => {
    const [update] = await run(newCache(), null);

    expect(update.status).toBe('error');
    expect(update.status === 'error' && update.error).toBeInstanceOf(ApiNotConfiguredError);
  });

  describe('a refresh still running when the session ends', () => {
    function pendingFetch() {
      let resolve: (value: { n: number }) => void = () => undefined;
      let received: AbortSignal | undefined;
      const fetch = (signal: AbortSignal) =>
        new Promise<{ n: number }>((done) => {
          received = signal;
          resolve = done;
        });
      return { fetch, resolve: (value: { n: number }) => resolve(value), signal: () => received };
    }

    it('sign-out (clear) aborts it, and its answer is neither saved nor shown', async () => {
      const cache = newCache();
      const pending = pendingFetch();
      const updates: ResourceState<{ n: number }>[] = [];
      const loading = loadCachedResource({
        cache,
        resource,
        key: 'k',
        fetch: pending.fetch,
        networkStatus: 'online',
        now: () => t1,
        onUpdate: (state) => updates.push(state),
      });
      await new Promise((resolve) => setTimeout(resolve, 0)); // the request is on the network

      await cache.clear();
      pending.resolve({ n: 1 }); // the answer arrives after sign-out
      await loading;

      expect(pending.signal()?.aborted).toBe(true);
      expect(updates).toEqual([]);
      expect(await cache.read(resource, 'k')).toBeNull();
    });

    // Security review of PR #65: A signs out; while the wipe runs, a mounted screen refreshes
    // (useCachedResource runs again when the network status changes). Its answer arrives after the
    // wipe, and must not be readable when B signs in.
    it('a refresh started DURING sign-out is neither saved nor readable in the next session', async () => {
      const cipher = new TestCipher();
      const store = new MemoryCacheStore();
      const cache = new OfflineCache({ store, cipher, now: () => t0 });
      let finishDestroy: () => void = () => undefined;
      const destroy = cipher.destroyKey.bind(cipher);
      jest.spyOn(cipher, 'destroyKey').mockImplementationOnce(async () => {
        await new Promise<void>((resolve) => (finishDestroy = resolve));
        await destroy();
      });
      const clearing = cache.clear(); // A signs out; the wipe pauses while the key is destroyed
      const pending = pendingFetch();
      const updates: ResourceState<{ n: number }>[] = [];
      const loading = loadCachedResource({
        cache,
        resource,
        key: 'k',
        fetch: pending.fetch,
        networkStatus: 'online',
        now: () => t1,
        onUpdate: (state) => updates.push(state),
      });
      await new Promise((resolve) => setTimeout(resolve, 0)); // the request is on the network

      finishDestroy();
      await clearing; // the wipe is done
      pending.resolve({ n: 1 }); // A's answer arrives after it
      await loading;

      // B signs in: nothing of A's is there.
      expect(await cache.read(resource, 'k')).toBeNull();
      expect(store.rows.size).toBe(0);
      expect(pending.signal()?.aborted).toBe(true);
      expect(updates).toEqual([]);
    });

    it('a saved copy is not shown while sign-out runs', async () => {
      const cipher = new TestCipher();
      const cache = new OfflineCache({ store: new MemoryCacheStore(), cipher, now: () => t0 });
      await cache.write(resource, 'k', { n: 1 });
      let finishDestroy: () => void = () => undefined;
      const destroy = cipher.destroyKey.bind(cipher);
      jest.spyOn(cipher, 'destroyKey').mockImplementationOnce(async () => {
        await new Promise<void>((resolve) => (finishDestroy = resolve));
        await destroy();
      });
      const clearing = cache.clear();

      const updates = await run(cache, null, 'offline');

      expect(updates).toEqual([{ status: 'error', error: expect.any(ApiNotConfiguredError) }]);
      finishDestroy();
      await clearing;
    });

    it('saves with the epoch it read before fetching', async () => {
      const cache = newCache();
      const epoch = cache.epoch;
      const write = jest.spyOn(cache, 'write');

      await run(cache, async () => ({ n: 1 }));

      expect(write).toHaveBeenCalledWith(resource, 'k', { n: 1 }, { epoch });
    });

    it('leaving the screen aborts it, and its answer is not saved', async () => {
      const cache = newCache();
      const pending = pendingFetch();
      const screen = new AbortController();
      const loading = loadCachedResource({
        cache,
        resource,
        key: 'k',
        fetch: pending.fetch,
        networkStatus: 'online',
        now: () => t1,
        onUpdate: () => undefined,
        signal: screen.signal,
      });
      await new Promise((resolve) => setTimeout(resolve, 0));

      screen.abort();
      pending.resolve({ n: 1 });
      await loading;

      expect(pending.signal()?.aborted).toBe(true);
      expect(await cache.read(resource, 'k')).toBeNull();
    });
  });
});

// Follow-up of PR #65: a load stopped by the cache's clear signal (sign-out's wipe) loads again,
// so a mounted screen does not stay on its loading skeleton. Leaving the screen does not.
describe('useCachedResource', () => {
  /* eslint-disable @typescript-eslint/no-require-imports */
  const { renderHook, waitFor } = require('@testing-library/react-native') as typeof import('@testing-library/react-native');
  const { createElement } = require('react') as typeof import('react');
  const { ServicesProvider } = require('@/services/app-services') as typeof import('@/services/app-services');
  const { useCachedResource } = require('@/cache/cached-resource') as typeof import('@/cache/cached-resource');
  const { createTestServices } = require('@/test/test-services') as typeof import('@/test/test-services');
  /* eslint-enable @typescript-eslint/no-require-imports */

  async function mount(fetch: (signal: AbortSignal) => Promise<{ n: number }>) {
    const services = createTestServices();
    const view = await renderHook(() => useCachedResource(resource, 'k', fetch, 'online'), {
      wrapper: ({ children }) => createElement(ServicesProvider, { services, children }),
    });
    return { services, view };
  }

  it('loads again when the clear signal aborted its load, and shows the new answer', async () => {
    const signals: AbortSignal[] = [];
    let call = 0;
    const fetch = jest.fn(
      (signal: AbortSignal) =>
        new Promise<{ n: number }>((resolve) => {
          signals.push(signal);
          call += 1;
          if (call > 1) {
            resolve({ n: call });
          } // the first never answers: sign-out stops it
        }),
    );
    const { services, view } = await mount(fetch);
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));

    await services.cache.clear();

    await waitFor(() => expect(view.result.current.state).toMatchObject({ status: 'ready', data: { n: 2 } }));
    expect(signals[0].aborted).toBe(true);
    await view.unmount();
  });

  it('does not load again when the screen went away', async () => {
    const fetch = jest.fn((_signal: AbortSignal) => new Promise<{ n: number }>(() => undefined));
    const { services, view } = await mount(fetch);
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));

    await view.unmount();
    await services.cache.clear();
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(fetch).toHaveBeenCalledTimes(1);
  });
});
