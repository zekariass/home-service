import { MemoryCacheStore } from '@/cache/memory-store';
import { CACHE_SCHEMA_VERSION, CacheClearError, OfflineCache, type CachedResource } from '@/cache/offline-cache';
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

  describe('payloads are bound to their row (associated data)', () => {
    it('a payload moved to another key is a miss, and is deleted', async () => {
      const { cache, store } = setUp();
      await cache.write(jobDetails, 'JB-0001', job);
      const row = (await store.get('jobDetails', 'JB-0001'))!;

      await store.put({ ...row, key: 'JB-0002' });

      expect(await cache.read(jobDetails, 'JB-0002')).toBeNull();
      expect(await store.get('jobDetails', 'JB-0002')).toBeNull();
    });

    it('a payload moved to another resource is a miss', async () => {
      const { cache, store } = setUp();
      const other: CachedResource<JobDetail> = { ...jobDetails, name: 'otherJobs' };
      await cache.write(jobDetails, 'JB-0001', job);
      const row = (await store.get('jobDetails', 'JB-0001'))!;

      await store.put({ ...row, resource: 'otherJobs' });

      expect(await cache.read(other, 'JB-0001')).toBeNull();
    });

    it('a row whose stored time was moved forward (to escape expiry) is a miss', async () => {
      const { cache, store, advance } = setUp();
      await cache.write(jobDetails, 'JB-0001', job);
      const row = (await store.get('jobDetails', 'JB-0001'))!;
      advance(60_001);

      await store.put({ ...row, storedAt: row.storedAt + 60_001 });

      expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    });

    it('a row whose version was edited to the current one is a miss', async () => {
      const { cache, store } = setUp();
      await cache.write({ ...jobDetails, version: 1 }, 'JB-0001', job);
      const row = (await store.get('jobDetails', 'JB-0001'))!;

      await store.put({ ...row, version: jobDetails.version });

      expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    });
  });

  describe('clear() during sign-out', () => {
    it('drops a write that started before clear(): nothing of the old session lands in the next', async () => {
      const { cache, store } = setUp();
      const epoch = cache.epoch; // read before the request, as loadCachedResource does

      await cache.clear();

      expect(await cache.write(jobDetails, 'JB-0001', job, { epoch })).toBe(false);
      expect(store.rows.size).toBe(0);
    });

    it('drops a write whose encryption was still running when clear() started', async () => {
      const { cache, store, cipher } = setUp();
      let finishEncrypt: () => void = () => undefined;
      const encrypt = cipher.encrypt.bind(cipher);
      jest.spyOn(cipher, 'encrypt').mockImplementationOnce(async (plaintext, associatedData) => {
        await new Promise<void>((resolve) => (finishEncrypt = resolve));
        return encrypt(plaintext, associatedData);
      });

      const writing = cache.write(jobDetails, 'JB-0001', job);
      await new Promise((resolve) => setTimeout(resolve, 0));
      await cache.clear();
      finishEncrypt();

      expect(await writing).toBe(false);
      expect(store.rows.size).toBe(0);
    });

    it('a read whose decryption was still running when clear() started returns nothing (issue #55)', async () => {
      const { cache, cipher } = setUp();
      await cache.write(jobDetails, 'JB-0001', job);
      let finishDecrypt: () => void = () => undefined;
      const decrypt = cipher.decrypt.bind(cipher);
      jest.spyOn(cipher, 'decrypt').mockImplementationOnce(async (payload, associatedData) => {
        const plaintext = await decrypt(payload, associatedData); // decrypted with the old key
        await new Promise<void>((resolve) => (finishDecrypt = resolve));
        return plaintext;
      });

      const reading = cache.read(jobDetails, 'JB-0001');
      await new Promise((resolve) => setTimeout(resolve, 0));
      await cache.clear();
      finishDecrypt();

      expect(await reading).toBeNull();
    });

    it('a read whose row lookup was still running when clear() started returns nothing', async () => {
      const { cache, store } = setUp();
      await cache.write(jobDetails, 'JB-0001', job);
      const row = await store.get('jobDetails', 'JB-0001');
      let finishGet: () => void = () => undefined;
      jest.spyOn(store, 'get').mockImplementationOnce(async () => {
        await new Promise<void>((resolve) => (finishGet = resolve));
        return row; // the row as it was before the wipe
      });

      const reading = cache.read(jobDetails, 'JB-0001');
      await new Promise((resolve) => setTimeout(resolve, 0));
      await cache.clear();
      finishGet();

      expect(await reading).toBeNull();
    });

    it('aborts the clear signal, and hands out a fresh one for the next session', async () => {
      const { cache } = setUp();
      const before = cache.clearSignal;

      await cache.clear();

      expect(before.aborted).toBe(true);
      expect(cache.clearSignal.aborted).toBe(false);
    });

    it('destroys the key before deleting the rows', async () => {
      const { cache, store, cipher } = setUp();
      const steps: string[] = [];
      jest.spyOn(cipher, 'destroyKey').mockImplementation(async () => void steps.push('key'));
      jest.spyOn(store, 'deleteAll').mockImplementation(async () => void steps.push('rows'));

      await cache.clear();

      expect(steps).toEqual(['key', 'rows']);
    });

    it('still destroys the key when the database fails, and reports the failure', async () => {
      const { cache, store, cipher } = setUp();
      await cache.write(jobDetails, 'JB-0001', job);
      jest.spyOn(store, 'deleteAll').mockRejectedValue(new Error('disk I/O error'));

      await expect(cache.clear()).rejects.toBeInstanceOf(CacheClearError);

      expect(cipher.destroyed).toBe(1);
      // The row is still there, but it can no longer be read.
      expect(store.rows.size).toBe(1);
      expect(await cache.read(jobDetails, 'JB-0001')).toBeNull();
    });

    it('still deletes the rows when the key cannot be destroyed, and reports the failure', async () => {
      const { cache, store, cipher } = setUp();
      await cache.write(jobDetails, 'JB-0001', job);
      jest.spyOn(cipher, 'destroyKey').mockRejectedValue(new Error('keystore unavailable'));

      await expect(cache.clear()).rejects.toBeInstanceOf(CacheClearError);

      expect(store.rows.size).toBe(0);
    });

    it('still runs when the cache could never be opened', async () => {
      const { cache, store, cipher } = setUp();
      jest.spyOn(store, 'schemaVersion').mockRejectedValue(new Error('database is locked'));

      await cache.clear();

      expect(cipher.destroyed).toBe(1);
    });
  });

  it('retries opening after a failed open instead of failing for the rest of the app run', async () => {
    const { cache, store } = setUp();
    jest.spyOn(store, 'schemaVersion').mockRejectedValueOnce(new Error('database is locked'));

    await expect(cache.read(jobDetails, 'JB-0001')).rejects.toThrow('database is locked');

    await cache.write(jobDetails, 'JB-0001', job);
    expect((await cache.read(jobDetails, 'JB-0001'))?.value).toEqual(job);
  });
});
