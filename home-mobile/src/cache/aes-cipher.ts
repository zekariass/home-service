// AES-256-GCM for cache payloads (expo-crypto), with the key in expo-secure-store (Android
// Keystore, iOS Keychain). The key never leaves secure storage except in memory, and
// deleting it makes every payload written with it unreadable.
//
// - No nonce is passed: the native side makes a random 96-bit nonce for every payload.
// - The associated data (the row a payload belongs to) is authenticated, not stored.
// - Key creation and key deletion run one at a time, so a key being created can never be
//   written back after `destroyKey()` deleted it.
// - An unusable stored key is discarded only while it is still the stored one
//   (`discardUnusableKey`), so a late error cannot delete a key created since (issue #55).
import { AESEncryptionKey, AESSealedData, aesDecryptAsync, aesEncryptAsync } from 'expo-crypto';

import { CACHE_KEY_NAME } from '@/session/secure-keys';
import type { SecureKeyValueStore } from '@/session/secure-store';

import { CacheKeyUnusableError, type CacheCipher } from './offline-cache';
import { utf8Decode, utf8Encode } from './utf8';

export { CACHE_KEY_NAME };

export class AesGcmCacheCipher implements CacheCipher {
  private key: AESEncryptionKey | undefined;
  /** The stored value that last failed to import, so only that one is ever discarded. */
  private unusableStored: string | undefined;
  private queue: Promise<unknown> = Promise.resolve();

  constructor(private readonly secureStore: SecureKeyValueStore) {}

  /** Runs key operations one after another, in the order they were asked for. */
  private serially<T>(task: () => Promise<T>): Promise<T> {
    const run = this.queue.then(task, task);
    this.queue = run.catch(() => undefined);
    return run;
  }

  private loadKey(create: boolean): Promise<AESEncryptionKey> {
    return this.serially(async () => {
      if (this.key !== undefined) {
        return this.key;
      }
      const stored = await this.secureStore.get(CACHE_KEY_NAME);
      if (stored !== null) {
        try {
          this.key = await AESEncryptionKey.import(stored, 'base64');
        } catch (cause) {
          this.unusableStored = stored;
          throw new CacheKeyUnusableError(cause); // the cache then discards it and its rows
        }
        return this.key;
      }
      if (!create) {
        throw new Error('No cache key');
      }
      const key = await AESEncryptionKey.generate();
      await this.secureStore.set(CACHE_KEY_NAME, await key.encoded('base64'));
      this.key = key;
      return key;
    });
  }

  async encrypt(plaintext: string, associatedData: string): Promise<string> {
    const key = await this.loadKey(true);
    const sealed = await aesEncryptAsync(utf8Encode(plaintext), key, { additionalData: utf8Encode(associatedData) });
    return sealed.combined('base64');
  }

  async decrypt(payload: string, associatedData: string): Promise<string> {
    const key = await this.loadKey(false);
    const plaintext = await aesDecryptAsync(AESSealedData.fromCombined(payload), key, {
      output: 'bytes',
      additionalData: utf8Encode(associatedData),
    });
    return utf8Decode(plaintext);
  }

  discardUnusableKey(onDiscarded: () => Promise<void>): Promise<void> {
    return this.serially(async () => {
      const stored = await this.secureStore.get(CACHE_KEY_NAME);
      if (stored !== null && stored !== this.unusableStored) {
        return; // A newer key replaced the one that failed: keep it and its rows.
      }
      this.key = undefined;
      this.unusableStored = undefined;
      if (stored !== null) {
        await this.secureStore.delete(CACHE_KEY_NAME);
      }
      await onDiscarded();
    });
  }

  destroyKey(): Promise<void> {
    this.key = undefined;
    return this.serially(async () => {
      this.key = undefined;
      await this.secureStore.delete(CACHE_KEY_NAME);
    });
  }
}
