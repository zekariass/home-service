// The services on a real device: SQLite, secure storage, AES-GCM and fetch.
import { randomUUID } from 'expo-crypto';

import { createApiClient } from '@/api/client';
import { AesGcmCacheCipher } from '@/cache/aes-cipher';
import { OfflineCache } from '@/cache/offline-cache';
import { buildApiConfig } from '@/config/api-config';
import { SqliteCacheStore, SqlitePreferenceStore, openAppDatabase } from '@/storage/database';
import { deviceSecureStore } from '@/session/secure-store';
import { SessionStore } from '@/session/session-store';
import { SessionWipe } from '@/session/session-wipe';

import type { AppServices } from './app-services';

export function createDeviceServices(): AppServices {
  const now = () => new Date();
  const apiConfig = buildApiConfig();
  const cache = new OfflineCache({
    store: new SqliteCacheStore(openAppDatabase),
    cipher: new AesGcmCacheCipher(deviceSecureStore),
    now,
  });
  // `__DEV__` is false in every release build: no placeholder session there (tested).
  const sessions = new SessionStore(deviceSecureStore, __DEV__, now);
  const preferences = new SqlitePreferenceStore(openAppDatabase);
  return {
    api: apiConfig.ok ? createApiClient({ config: apiConfig.config, newCorrelationId: randomUUID }) : null,
    apiConfig,
    cache,
    sessions,
    preferences,
    sessionWipe: new SessionWipe({ sessions, cache, preferences }),
    now,
  };
}
