import { ApiError } from '@/api/client';
import { ApiNotConfiguredError, loadCachedResource, type ResourceState } from '@/cache/cached-resource';
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache, type CachedResource } from '@/cache/offline-cache';
import type { NetworkStatus } from '@/network/network-status';
import { TestCipher } from '@/test/test-services';

const resource: CachedResource<{ readonly n: number }> = { name: 'thing', version: 1, maxAgeMs: 60_000 };
const t0 = new Date('2026-12-24T05:00:00Z');
const t1 = new Date('2026-12-24T05:00:30Z');

async function run(cache: OfflineCache, fetch: (() => Promise<{ n: number }>) | null, networkStatus: NetworkStatus = 'online') {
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
});
