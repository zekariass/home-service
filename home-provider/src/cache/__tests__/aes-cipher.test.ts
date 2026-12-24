// The AES-GCM cipher with expo-crypto replaced by a fake that behaves like it for these
// purposes: keys are random, and a payload decrypts only with the key it was sealed with.
import { AesGcmCacheCipher, CACHE_KEY_NAME } from '@/cache/aes-cipher';
import { MemorySecureStore } from '@/session/secure-store';

jest.mock('expo-crypto', () => {
  let next = 0;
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
    AESEncryptionKey: FakeKey,
    AESSealedData: FakeSealed,
    aesEncryptAsync: async (bytes: Uint8Array, key: FakeKey) =>
      new FakeSealed(`${key.id}|${Array.from(bytes).join(',')}`),
    aesDecryptAsync: async (sealed: FakeSealed, key: FakeKey) => {
      const [keyId, data] = sealed.text.split('|');
      if (keyId !== key.id) {
        throw new Error('authentication tag mismatch');
      }
      return Uint8Array.from(data.split(',').map(Number));
    },
  };
});

describe('AesGcmCacheCipher', () => {
  it('creates one key on first use, keeps it in secure storage, and round-trips Amharic', async () => {
    const secureStore = new MemorySecureStore();
    const cipher = new AesGcmCacheCipher(secureStore);

    const payload = await cipher.encrypt('{"landmark":"ሰማያዊ በር"}');
    expect(secureStore.values.get(CACHE_KEY_NAME)).toBeDefined();
    expect(payload).not.toContain('ሰማያዊ');

    // A new instance (the next app start) reads the same key back from secure storage.
    const again = new AesGcmCacheCipher(secureStore);
    expect(await again.decrypt(payload)).toBe('{"landmark":"ሰማያዊ በር"}');
  });

  it('cannot decrypt anything once the key is destroyed', async () => {
    const secureStore = new MemorySecureStore();
    const cipher = new AesGcmCacheCipher(secureStore);
    const payload = await cipher.encrypt('secret-free test value');

    await cipher.destroyKey();

    expect(secureStore.values.has(CACHE_KEY_NAME)).toBe(false);
    await expect(cipher.decrypt(payload)).rejects.toThrow();
    // A later write makes a new key, which still cannot read the old payload.
    await cipher.encrypt('next');
    await expect(cipher.decrypt(payload)).rejects.toThrow();
  });
});
