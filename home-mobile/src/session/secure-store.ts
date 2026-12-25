// Secure storage for credentials and keys: expo-secure-store (Android Keystore-encrypted
// SharedPreferences, iOS Keychain). The refresh token from real sign-in (P1.M1) goes here and nowhere else:
// never in the offline cache, preferences, logs or Redux-style state that gets persisted.
import * as SecureStore from 'expo-secure-store';

export interface SecureKeyValueStore {
  get(key: string): Promise<string | null>;
  set(key: string, value: string): Promise<void>;
  delete(key: string): Promise<void>;
}

const options: SecureStore.SecureStoreOptions = {
  // iOS: readable only while the device is unlocked, and never restored onto another device.
  keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
};

export const deviceSecureStore: SecureKeyValueStore = {
  get: (key) => SecureStore.getItemAsync(key, options),
  set: (key, value) => SecureStore.setItemAsync(key, value, options),
  delete: (key) => SecureStore.deleteItemAsync(key, options),
};

export class MemorySecureStore implements SecureKeyValueStore {
  readonly values = new Map<string, string>();

  async get(key: string): Promise<string | null> {
    return this.values.get(key) ?? null;
  }

  async set(key: string, value: string): Promise<void> {
    this.values.set(key, value);
  }

  async delete(key: string): Promise<void> {
    this.values.delete(key);
  }
}
