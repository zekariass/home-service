// AES-256-GCM for cache payloads (expo-crypto), with the key in expo-secure-store (Android
// Keystore, iOS Keychain). The key never leaves secure storage except in memory, and
// deleting it makes every payload written with it unreadable.
import { AESEncryptionKey, AESSealedData, aesDecryptAsync, aesEncryptAsync } from 'expo-crypto';

import type { SecureKeyValueStore } from '@/session/secure-store';

import type { CacheCipher } from './offline-cache';
import { utf8Decode, utf8Encode } from './utf8';

export const CACHE_KEY_NAME = 'offline-cache-key-v1';

export class AesGcmCacheCipher implements CacheCipher {
  private key: Promise<AESEncryptionKey> | undefined;

  constructor(private readonly secureStore: SecureKeyValueStore) {}

  private loadKey(create: boolean): Promise<AESEncryptionKey> {
    this.key ??= (async () => {
      const stored = await this.secureStore.get(CACHE_KEY_NAME);
      if (stored !== null) {
        return AESEncryptionKey.import(stored, 'base64');
      }
      if (!create) {
        throw new Error('No cache key');
      }
      const key = await AESEncryptionKey.generate();
      await this.secureStore.set(CACHE_KEY_NAME, await key.encoded('base64'));
      return key;
    })().catch((error: unknown) => {
      this.key = undefined;
      throw error;
    });
    return this.key;
  }

  async encrypt(plaintext: string): Promise<string> {
    const sealed = await aesEncryptAsync(utf8Encode(plaintext), await this.loadKey(true));
    return sealed.combined('base64');
  }

  async decrypt(payload: string): Promise<string> {
    const key = await this.loadKey(false);
    const plaintext = await aesDecryptAsync(AESSealedData.fromCombined(payload), key, { output: 'bytes' });
    return utf8Decode(plaintext);
  }

  async destroyKey(): Promise<void> {
    this.key = undefined;
    await this.secureStore.delete(CACHE_KEY_NAME);
  }
}
