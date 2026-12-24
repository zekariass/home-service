// The AES-GCM cipher with expo-crypto replaced by a fake that behaves like it for these
// purposes: keys are random, a payload decrypts only with the key and the associated data it
// was sealed with, and a stored key that is not a key cannot be imported. The fake records the
// options it was called with, so the tests can prove what the cipher asks the native side for.
import { AesGcmCacheCipher, CACHE_KEY_NAME } from '@/cache/aes-cipher';
import { MemoryCacheStore } from '@/cache/memory-store';
import { CACHE_SCHEMA_VERSION, CacheKeyUnusableError, OfflineCache, type CachedResource } from '@/cache/offline-cache';
import { utf8Encode } from '@/cache/utf8';
import { MemorySecureStore } from '@/session/secure-store';

jest.mock('expo-crypto', () => {
  const calls = { encrypt: [] as unknown[], decrypt: [] as unknown[] };
  let next = 0;
  const bytesOf = (data: unknown) => (data instanceof Uint8Array ? Array.from(data).join(',') : String(data));
  class FakeKey {
    id: string;
    constructor(keyId: string) {
      this.id = keyId;
    }
    static async generate() {
      next += 1;
      return new FakeKey(`key${next}`);
    }
    static async import(encoded: string) {
      if (!encoded.startsWith('key')) {
        throw new Error('InvalidKeyLengthException'); // what a corrupt stored key gives
      }
      return new FakeKey(encoded);
    }
    async encoded() {
      return this.id;
    }
  }
  class FakeSealed {
    text: string;
    constructor(sealedText: string) {
      this.text = sealedText;
    }
    static fromCombined(text: string) {
      return new FakeSealed(text);
    }
    combined() {
      return this.text;
    }
  }
  return {
    __calls: calls,
    AESEncryptionKey: FakeKey,
    AESSealedData: FakeSealed,
    aesEncryptAsync: async (bytes: Uint8Array, key: FakeKey, options?: { additionalData?: unknown }) => {
      calls.encrypt.push(options);
      return new FakeSealed(`${key.id}|${bytesOf(options?.additionalData)}|${Array.from(bytes).join(',')}`);
    },
    aesDecryptAsync: async (sealed: FakeSealed, key: FakeKey, options?: { additionalData?: unknown }) => {
      calls.decrypt.push(options);
      const [keyId, associatedData, data] = sealed.text.split('|');
      if (keyId !== key.id || associatedData !== bytesOf(options?.additionalData)) {
        throw new Error('authentication tag mismatch');
      }
      return Uint8Array.from(data.split(',').map(Number));
    },
  };
});

const cryptoCalls = (jest.requireMock('expo-crypto') as { __calls: { encrypt: unknown[]; decrypt: unknown[] } }).__calls;

beforeEach(() => {
  cryptoCalls.encrypt.length = 0;
  cryptoCalls.decrypt.length = 0;
});

describe('AesGcmCacheCipher', () => {
  it('creates one key on first use, keeps it in secure storage, and round-trips Amharic', async () => {
    const secureStore = new MemorySecureStore();
    const cipher = new AesGcmCacheCipher(secureStore);

    const payload = await cipher.encrypt('{"landmark":"ሰማያዊ በር"}', 'row-1');
    expect(secureStore.values.get(CACHE_KEY_NAME)).toBeDefined();
    expect(payload).not.toContain('ሰማያዊ');

    // A new instance (the next app start) reads the same key back from secure storage.
    const again = new AesGcmCacheCipher(secureStore);
    expect(await again.decrypt(payload, 'row-1')).toBe('{"landmark":"ሰማያዊ በር"}');
  });

  it('lets the native side choose a random nonce, and authenticates the associated data', async () => {
    const cipher = new AesGcmCacheCipher(new MemorySecureStore());

    const payload = await cipher.encrypt('value', 'row-1');
    await cipher.decrypt(payload, 'row-1');

    expect(cryptoCalls.encrypt).toEqual([{ additionalData: utf8Encode('row-1') }]);
    expect(cryptoCalls.encrypt[0]).not.toHaveProperty('nonce');
    expect(cryptoCalls.decrypt).toEqual([{ output: 'bytes', additionalData: utf8Encode('row-1') }]);
  });

  it('does not decrypt a payload with the associated data of another row', async () => {
    const cipher = new AesGcmCacheCipher(new MemorySecureStore());
    const payload = await cipher.encrypt('value', 'row-1');

    await expect(cipher.decrypt(payload, 'row-2')).rejects.toThrow();
  });

  it('cannot decrypt anything once the key is destroyed', async () => {
    const secureStore = new MemorySecureStore();
    const cipher = new AesGcmCacheCipher(secureStore);
    const payload = await cipher.encrypt('secret-free test value', 'row-1');

    await cipher.destroyKey();

    expect(secureStore.values.has(CACHE_KEY_NAME)).toBe(false);
    await expect(cipher.decrypt(payload, 'row-1')).rejects.toThrow();
    // A later write makes a new key, which still cannot read the old payload.
    await cipher.encrypt('next', 'row-2');
    await expect(cipher.decrypt(payload, 'row-1')).rejects.toThrow();
  });

  it('reports a stored key that cannot be imported as unusable', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(CACHE_KEY_NAME, 'not-a-key');
    const cipher = new AesGcmCacheCipher(secureStore);

    await expect(cipher.encrypt('value', 'row-1')).rejects.toBeInstanceOf(CacheKeyUnusableError);
    await expect(cipher.decrypt('anything', 'row-1')).rejects.toBeInstanceOf(CacheKeyUnusableError);
  });

  it('a key still being created when destroyKey() runs is never written back', async () => {
    const values = new Map<string, string>();
    let finishSet: () => void = () => undefined;
    const slowStore = {
      get: async (key: string) => values.get(key) ?? null,
      // The first write's key reaches secure storage late, as on a slow Keystore.
      set: (key: string, value: string) =>
        new Promise<void>((resolve) => {
          finishSet = () => {
            values.set(key, value);
            resolve();
          };
        }),
      delete: async (key: string) => {
        values.delete(key);
      },
    };
    const cipher = new AesGcmCacheCipher(slowStore);

    const writing = cipher.encrypt('value', 'row-1');
    await new Promise((resolve) => setTimeout(resolve, 0)); // the key is generated, its save pending
    const destroying = cipher.destroyKey();
    finishSet();
    await writing;
    await destroying;

    expect(values.has(CACHE_KEY_NAME)).toBe(false);
  });
});

describe('AesGcmCacheCipher.discardUnusableKey', () => {
  it('discards the key that failed, and then the rows', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(CACHE_KEY_NAME, 'not-a-key');
    const cipher = new AesGcmCacheCipher(secureStore);
    await expect(cipher.decrypt('payload', 'row-1')).rejects.toBeInstanceOf(CacheKeyUnusableError);
    const onDiscarded = jest.fn(async () => undefined);

    await cipher.discardUnusableKey(onDiscarded);

    expect(secureStore.values.has(CACHE_KEY_NAME)).toBe(false);
    expect(onDiscarded).toHaveBeenCalledTimes(1);
  });

  it('a late discard keeps the key a concurrent write created since, and its rows (issue #55)', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(CACHE_KEY_NAME, 'not-a-key');
    const cipher = new AesGcmCacheCipher(secureStore);
    // A read and a write both meet the corrupt key.
    await expect(cipher.decrypt('payload', 'row-1')).rejects.toBeInstanceOf(CacheKeyUnusableError);
    await expect(cipher.encrypt('{"n":1}', 'row-2')).rejects.toBeInstanceOf(CacheKeyUnusableError);
    // The write discards it and creates a new key for its row.
    await cipher.discardUnusableKey(async () => undefined);
    const payload = await cipher.encrypt('{"n":1}', 'row-2');
    const newKey = secureStore.values.get(CACHE_KEY_NAME);
    expect(newKey).toMatch(/^key/);

    // Then the read's discard runs.
    const onDiscarded = jest.fn(async () => undefined);
    await cipher.discardUnusableKey(onDiscarded);

    expect(secureStore.values.get(CACHE_KEY_NAME)).toBe(newKey);
    expect(onDiscarded).not.toHaveBeenCalled();
    expect(await cipher.decrypt(payload, 'row-2')).toBe('{"n":1}');
  });
});

describe('OfflineCache with AesGcmCacheCipher', () => {
  const resource: CachedResource<{ readonly n: number }> = { name: 'thing', version: 1, maxAgeMs: 60_000 };

  it('replaces a corrupt stored key, dropping the rows it can no longer read', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(CACHE_KEY_NAME, 'not-a-key');
    const store = new MemoryCacheStore();
    store.version = CACHE_SCHEMA_VERSION;
    await store.put({ resource: 'thing', key: 'old', version: 1, storedAt: 0, payload: 'sealed-with-the-lost-key' });
    const cache = new OfflineCache({ store, cipher: new AesGcmCacheCipher(secureStore), now: () => new Date(0) });

    expect(await cache.write(resource, 'k', { n: 1 })).toBe(true);

    expect(secureStore.values.get(CACHE_KEY_NAME)).toMatch(/^key/);
    expect(await store.get('thing', 'old')).toBeNull();
    expect((await cache.read(resource, 'k'))?.value).toEqual({ n: 1 });
  });

  it('a read that meets a corrupt key is a miss, and the cache works again afterwards', async () => {
    const secureStore = new MemorySecureStore();
    const store = new MemoryCacheStore();
    const cache = new OfflineCache({ store, cipher: new AesGcmCacheCipher(secureStore), now: () => new Date(0) });
    await cache.write(resource, 'k', { n: 1 });
    await secureStore.set(CACHE_KEY_NAME, 'not-a-key');
    const restarted = new OfflineCache({ store, cipher: new AesGcmCacheCipher(secureStore), now: () => new Date(0) });

    expect(await restarted.read(resource, 'k')).toBeNull();
    expect(store.rows.size).toBe(0);
    expect(secureStore.values.has(CACHE_KEY_NAME)).toBe(false);
    await restarted.write(resource, 'k', { n: 2 });
    expect((await restarted.read(resource, 'k'))?.value).toEqual({ n: 2 });
  });
});
