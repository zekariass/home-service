// Every key this app keeps in secure storage, in one place: a fresh install removes them all
// (installation.ts). Add a key here when a feature stores something new in secure storage.
import { DEVICE_ID_KEY } from './device-id';
import { SESSION_KEY } from './session-store';
import { WIPE_PENDING_KEY } from './session-wipe';

/** The offline cache's AES key (src/cache/aes-cipher.ts). */
export const CACHE_KEY_NAME = 'offline-cache-key-v1';

export const SECURE_STORE_KEYS: readonly string[] = [SESSION_KEY, CACHE_KEY_NAME, WIPE_PENDING_KEY, DEVICE_ID_KEY];
