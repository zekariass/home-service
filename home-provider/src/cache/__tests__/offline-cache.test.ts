import { MemoryCacheStore } from '@/cache/memory-store';
import { CACHE_SCHEMA_VERSION, OfflineCache, type CachedResource } from '@/cache/offline-cache';
import { TestCipher } from '@/test/test-services';

interface JobDetail {
  readonly reference: string;
  readonly landmark: string;
}

const jobDetails: CachedResource<JobDetail> = { name: 'jobDetails', version: 2, maxAgeMs: 60_000 };
const job: JobDetail = { reference: 'JB-0001', landmark: 'ከሰማያዊው በር ጀርባ (fake test landmark)' };

function setUp(start = new Date('2026-12-24T05:00:00Z')) {
  let now = start;
  const store = new MemoryCacheStore();
  const cipher = new TestCipher();
  const cache = new OfflineCache({ store, cipher, now: () => now });
  return { store, cipher, cache, advance: (ms: number) => (now = new Date(now.getTime() + ms)) };
}

describe('OfflineCache', () => {
  it('returns what was written, with the time it was stored', async () => {
    const { cache } = setUp();
    await cache.write(jobDetails, 'JB-0001', job);

    expect(await cache.read(jobDetails, 'JB-0001')).toEqual({
      value: job,
      storedAt: new Date('2026-12-24T05:00:00Z'),
    });
    expect(await cache.read(jobDetails, 'JB-0002')).toBeNull();
  });

  it('stores only ciphertext, never the value as written', async () => {
    const { cache, store } = setUp();
    await cache.write(jobDetails, 'JB-0001', job);

    const row = await store.get('jobDetails', 'JB-0001');
    expect(row?.payload).toBeDefined();
    expect(row?.payload).not.toContain('JB-0001');
    expect(row?.payload).not.toContain(JSON.stringify(job));
  });

  it('ignores and deletes an entry written by an older version of the resource', async () => {
    const { cache, store } = setUp();
    await cache.write({ ...jobDetails, version: 1 }, 'JB-0001', job);

    expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    expect(await store.get('jobDetails', 'JB-0001')).toBeNull();
  });

  it('ignores and deletes an entry older than the resource allows', async () => {
    const { cache, store, advance } = setUp();
    await cache.write(jobDetails, 'JB-0001', job);

    advance(60_000);
    expect(await cache.read(jobDetails, 'JB-0001')).not.toBeNull();
    advance(1);
    expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    expect(await store.get('jobDetails', 'JB-0001')).toBeNull();
  });

  it('treats a value that fails the resource check as a miss', async () => {
    const { cache } = setUp();
    const strict: CachedResource<JobDetail> = { ...jobDetails, parse: () => undefined };
    await cache.write(strict, 'JB-0001', job);

    expect(await cache.read(strict, 'JB-0001')).toBeNull();
  });

  it('clear() deletes every entry and the key, so nothing written before can be read', async () => {
    const { cache, store, cipher } = setUp();
    await cache.write(jobDetails, 'JB-0001', job);
    const before = await store.get('jobDetails', 'JB-0001');

    await cache.clear();

    expect(store.rows.size).toBe(0);
    expect(cipher.destroyed).toBe(1);
    // Even a row that survived (for example restored from a backup) cannot be read any more.
    await store.put(before!);
    expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    expect(await store.get('jobDetails', 'JB-0001')).toBeNull();
  });

  it('removeResource() invalidates one resource only', async () => {
    const { cache } = setUp();
    const markets: CachedResource<string[]> = { name: 'markets', version: 1, maxAgeMs: 60_000 };
    await cache.write(jobDetails, 'JB-0001', job);
    await cache.write(markets, 'active', ['ET']);

    await cache.removeResource(jobDetails);

    expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    expect((await cache.read(markets, 'active'))?.value).toEqual(['ET']);
  });

  it('wipes a cache written with another storage layout when it opens', async () => {
    const store = new MemoryCacheStore();
    store.version = CACHE_SCHEMA_VERSION + 1;
    await store.put({ resource: 'jobDetails', key: 'JB-0001', version: 2, storedAt: 0, payload: 'x' });

    const cache = new OfflineCache({ store, cipher: new TestCipher(), now: () => new Date(0) });
    expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    expect(store.rows.size).toBe(0);
    expect(store.version).toBe(CACHE_SCHEMA_VERSION);
  });
});
