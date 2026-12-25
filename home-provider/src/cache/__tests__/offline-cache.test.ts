import { MemoryCacheStore } from '@/cache/memory-store';
import { CACHE_SCHEMA_VERSION, CacheClearError, OfflineCache, type CachedResource } from '@/cache/offline-cache';
import { TestCipher } from '@/test/test-services';

interface BookingDetail {
  readonly reference: string;
  readonly landmark: string;
}

const bookingDetails: CachedResource<BookingDetail> = { name: 'bookingDetails', version: 2, maxAgeMs: 60_000 };
const booking: BookingDetail = { reference: 'BK-0001', landmark: 'ከሰማያዊው በር ጀርባ (fake test landmark)' };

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
    await cache.write(bookingDetails, 'BK-0001', booking);

    expect(await cache.read(bookingDetails, 'BK-0001')).toEqual({
      value: booking,
      storedAt: new Date('2026-12-24T05:00:00Z'),
    });
    expect(await cache.read(bookingDetails, 'BK-0002')).toBeNull();
  });

  it('stores only ciphertext, never the value as written', async () => {
    const { cache, store } = setUp();
    await cache.write(bookingDetails, 'BK-0001', booking);

    const row = await store.get('bookingDetails', 'BK-0001');
    expect(row?.payload).toBeDefined();
    expect(row?.payload).not.toContain('BK-0001');
    expect(row?.payload).not.toContain(JSON.stringify(booking));
  });

  it('ignores and deletes an entry written by an older version of the resource', async () => {
    const { cache, store } = setUp();
    await cache.write({ ...bookingDetails, version: 1 }, 'BK-0001', booking);

    expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    expect(await store.get('bookingDetails', 'BK-0001')).toBeNull();
  });

  it('ignores and deletes an entry older than the resource allows', async () => {
    const { cache, store, advance } = setUp();
    await cache.write(bookingDetails, 'BK-0001', booking);

    advance(60_000);
    expect(await cache.read(bookingDetails, 'BK-0001')).not.toBeNull();
    advance(1);
    expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    expect(await store.get('bookingDetails', 'BK-0001')).toBeNull();
  });

  it('treats a value that fails the resource check as a miss', async () => {
    const { cache } = setUp();
    const strict: CachedResource<BookingDetail> = { ...bookingDetails, parse: () => undefined };
    await cache.write(strict, 'BK-0001', booking);

    expect(await cache.read(strict, 'BK-0001')).toBeNull();
  });

  it('clear() deletes every entry and the key, so nothing written before can be read', async () => {
    const { cache, store, cipher } = setUp();
    await cache.write(bookingDetails, 'BK-0001', booking);
    const before = await store.get('bookingDetails', 'BK-0001');

    await cache.clear();

    expect(store.rows.size).toBe(0);
    expect(cipher.destroyed).toBe(1);
    // Even a row that survived (for example restored from a backup) cannot be read any more.
    await store.put(before!);
    expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    expect(await store.get('bookingDetails', 'BK-0001')).toBeNull();
  });

  it('removeResource() invalidates one resource only', async () => {
    const { cache } = setUp();
    const markets: CachedResource<string[]> = { name: 'markets', version: 1, maxAgeMs: 60_000 };
    await cache.write(bookingDetails, 'BK-0001', booking);
    await cache.write(markets, 'active', ['ET']);

    await cache.removeResource(bookingDetails);

    expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    expect((await cache.read(markets, 'active'))?.value).toEqual(['ET']);
  });

  it('wipes a cache written with another storage layout when it opens', async () => {
    const store = new MemoryCacheStore();
    store.version = CACHE_SCHEMA_VERSION + 1;
    await store.put({ resource: 'bookingDetails', key: 'BK-0001', version: 2, storedAt: 0, payload: 'x' });

    const cache = new OfflineCache({ store, cipher: new TestCipher(), now: () => new Date(0) });
    expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    expect(store.rows.size).toBe(0);
    expect(store.version).toBe(CACHE_SCHEMA_VERSION);
  });

  describe('payloads are bound to their row (associated data)', () => {
    it('a payload moved to another key is a miss, and is deleted', async () => {
      const { cache, store } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
      const row = (await store.get('bookingDetails', 'BK-0001'))!;

      await store.put({ ...row, key: 'BK-0002' });

      expect(await cache.read(bookingDetails, 'BK-0002')).toBeNull();
      expect(await store.get('bookingDetails', 'BK-0002')).toBeNull();
    });

    it('a payload moved to another resource is a miss', async () => {
      const { cache, store } = setUp();
      const other: CachedResource<BookingDetail> = { ...bookingDetails, name: 'otherBookings' };
      await cache.write(bookingDetails, 'BK-0001', booking);
      const row = (await store.get('bookingDetails', 'BK-0001'))!;

      await store.put({ ...row, resource: 'otherBookings' });

      expect(await cache.read(other, 'BK-0001')).toBeNull();
    });

    it('a row whose stored time was moved forward (to escape expiry) is a miss', async () => {
      const { cache, store, advance } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
      const row = (await store.get('bookingDetails', 'BK-0001'))!;
      advance(60_001);

      await store.put({ ...row, storedAt: row.storedAt + 60_001 });

      expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    });

    it('a row whose version was edited to the current one is a miss', async () => {
      const { cache, store } = setUp();
      await cache.write({ ...bookingDetails, version: 1 }, 'BK-0001', booking);
      const row = (await store.get('bookingDetails', 'BK-0001'))!;

      await store.put({ ...row, version: bookingDetails.version });

      expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    });
  });

  describe('clear() during sign-out', () => {
    it('drops a write that started before clear(): nothing of the old session lands in the next', async () => {
      const { cache, store } = setUp();
      const epoch = cache.epoch; // read before the request, as loadCachedResource does

      await cache.clear();

      expect(await cache.write(bookingDetails, 'BK-0001', booking, { epoch })).toBe(false);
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

      const writing = cache.write(bookingDetails, 'BK-0001', booking);
      await new Promise((resolve) => setTimeout(resolve, 0));
      await cache.clear();
      finishEncrypt();

      expect(await writing).toBe(false);
      expect(store.rows.size).toBe(0);
    });

    it('a read whose decryption was still running when clear() started returns nothing (issue #55)', async () => {
      const { cache, cipher } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
      let finishDecrypt: () => void = () => undefined;
      const decrypt = cipher.decrypt.bind(cipher);
      jest.spyOn(cipher, 'decrypt').mockImplementationOnce(async (payload, associatedData) => {
        const plaintext = await decrypt(payload, associatedData); // decrypted with the old key
        await new Promise<void>((resolve) => (finishDecrypt = resolve));
        return plaintext;
      });

      const reading = cache.read(bookingDetails, 'BK-0001');
      await new Promise((resolve) => setTimeout(resolve, 0));
      await cache.clear();
      finishDecrypt();

      expect(await reading).toBeNull();
    });

    it('a read whose row lookup was still running when clear() started returns nothing', async () => {
      const { cache, store } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
      const row = await store.get('bookingDetails', 'BK-0001');
      let finishGet: () => void = () => undefined;
      jest.spyOn(store, 'get').mockImplementationOnce(async () => {
        await new Promise<void>((resolve) => (finishGet = resolve));
        return row; // the row as it was before the wipe
      });

      const reading = cache.read(bookingDetails, 'BK-0001');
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
      await cache.write(bookingDetails, 'BK-0001', booking);
      jest.spyOn(store, 'deleteAll').mockRejectedValue(new Error('disk I/O error'));

      await expect(cache.clear()).rejects.toBeInstanceOf(CacheClearError);

      expect(cipher.destroyed).toBe(1);
      // The row is still there, but it can no longer be read.
      expect(store.rows.size).toBe(1);
      expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
    });

    it('still deletes the rows when the key cannot be destroyed, and reports the failure', async () => {
      const { cache, store, cipher } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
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

  describe('locked while a wipe runs or is pending (security review, PR #65)', () => {
    function pauseDestroyKey(cipher: TestCipher) {
      let finish: () => void = () => undefined;
      const destroy = cipher.destroyKey.bind(cipher);
      jest.spyOn(cipher, 'destroyKey').mockImplementationOnce(async () => {
        await new Promise<void>((resolve) => (finish = resolve));
        await destroy();
      });
      return () => finish();
    }

    it('while clear() runs, reads miss and writes are dropped', async () => {
      const { cache, store, cipher } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
      const finish = pauseDestroyKey(cipher);
      const clearing = cache.clear();

      expect(cache.locked).toBe(true);
      expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
      expect(await cache.write(bookingDetails, 'BK-0002', booking)).toBe(false);
      finish();
      await clearing;

      expect(cache.locked).toBe(false);
      expect(store.rows.size).toBe(0);
      expect(await cache.write(bookingDetails, 'BK-0002', booking)).toBe(true);
    });

    it('drops a write whose epoch was read while clear() ran, even after it finished', async () => {
      const { cache, store, cipher } = setUp();
      const finish = pauseDestroyKey(cipher);
      const clearing = cache.clear();
      const epoch = cache.epoch; // a request starts during sign-out
      finish();
      await clearing;

      expect(await cache.write(bookingDetails, 'BK-0001', booking, { epoch })).toBe(false);
      expect(store.rows.size).toBe(0);
    });

    it('stays locked after a clear() that failed, until one succeeds', async () => {
      const { cache, cipher } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);
      jest.spyOn(cipher, 'destroyKey').mockRejectedValueOnce(new Error('keystore unavailable'));
      await expect(cache.clear()).rejects.toBeInstanceOf(CacheClearError);

      expect(cache.locked).toBe(true);
      expect(await cache.write(bookingDetails, 'BK-0002', booking)).toBe(false);
      expect(await cache.read(bookingDetails, 'BK-0002')).toBeNull();

      await cache.clear();
      expect(cache.locked).toBe(false);
      expect(await cache.write(bookingDetails, 'BK-0002', booking)).toBe(true);
      expect(await cache.read(bookingDetails, 'BK-0002')).not.toBeNull();
    });

    it('lock() hides what is saved and drops writes until a clear() succeeds', async () => {
      const { cache, store } = setUp();
      await cache.write(bookingDetails, 'BK-0001', booking);

      cache.lock();

      expect(await cache.read(bookingDetails, 'BK-0001')).toBeNull();
      expect(await cache.write(bookingDetails, 'BK-0002', booking)).toBe(false);
      expect(store.rows.size).toBe(1); // still there, but not readable
      await cache.clear();
      expect(cache.locked).toBe(false);
      expect(store.rows.size).toBe(0);
    });

    it('a clear() that finishes while another still runs leaves the cache locked', async () => {
      const { cache, cipher } = setUp();
      const finishFirst = pauseDestroyKey(cipher);
      const first = cache.clear();
      const second = cache.clear(); // not paused: finishes first

      await second;
      expect(cache.locked).toBe(true);
      finishFirst();
      await first;
      expect(cache.locked).toBe(false);
    });
  });

  describe('personal resources are bound to the account (security review, PR #65)', () => {
    const bookings: CachedResource<BookingDetail> = { ...bookingDetails, name: 'myBookings', personal: true };

    it("one account's entries do not decrypt for another", async () => {
      const { cache, store } = setUp();
      cache.setAccount('0b7c2d3e-0000-4000-8000-00000000000a');
      await cache.write(bookings, 'BK-0001', booking);
      expect((await cache.read(bookings, 'BK-0001'))?.value).toEqual(booking);

      cache.setAccount('0b7c2d3e-0000-4000-8000-00000000000b');

      expect(await cache.read(bookings, 'BK-0001')).toBeNull();
      expect(store.rows.size).toBe(0); // unreadable, so deleted
    });

    it('without an account nothing personal is read or written; reference data still is', async () => {
      const { cache } = setUp();
      cache.setAccount('0b7c2d3e-0000-4000-8000-00000000000a');
      await cache.write(bookings, 'BK-0001', booking);
      cache.setAccount(null);

      expect(await cache.read(bookings, 'BK-0001')).toBeNull();
      expect(await cache.write(bookings, 'BK-0002', booking)).toBe(false);
      expect(await cache.write(bookingDetails, 'BK-0003', booking)).toBe(true);
      expect(await cache.read(bookingDetails, 'BK-0003')).not.toBeNull();
    });
  });

  it('retries opening after a failed open instead of failing for the rest of the app run', async () => {
    const { cache, store } = setUp();
    jest.spyOn(store, 'schemaVersion').mockRejectedValueOnce(new Error('database is locked'));

    await expect(cache.read(bookingDetails, 'BK-0001')).rejects.toThrow('database is locked');

    await cache.write(bookingDetails, 'BK-0001', booking);
    expect((await cache.read(bookingDetails, 'BK-0001'))?.value).toEqual(booking);
  });
});
