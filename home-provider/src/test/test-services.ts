// Memory versions of the app's services for tests. Nothing here touches a device API.
import { createApiClient } from '@/api/client';
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache, type CacheCipher } from '@/cache/offline-cache';
import type { ApiConfigResult } from '@/config/api-config';
import { MemoryPreferenceStore } from '@/preferences/preferences';
import type { AppServices } from '@/services/app-services';
import { MemorySecureStore } from '@/session/secure-store';
import { SessionStore } from '@/session/session-store';

/**
 * A stand-in for AES-GCM: reversible, keyed, and never stores the plaintext as it is. A payload
 * written under one key does not decrypt under the next, as with the real cipher.
 */
export class TestCipher implements CacheCipher {
  keyGeneration = 1;
  destroyed = 0;

  async encrypt(plaintext: string): Promise<string> {
    const reversed = Array.from(plaintext).reverse().join('');
    return `k${this.keyGeneration}:${encodeURIComponent(reversed)}`;
  }

  async decrypt(payload: string): Promise<string> {
    const prefix = `k${this.keyGeneration}:`;
    if (!payload.startsWith(prefix)) {
      throw new Error('Wrong key');
    }
    return Array.from(decodeURIComponent(payload.slice(prefix.length))).reverse().join('');
  }

  async destroyKey(): Promise<void> {
    this.destroyed++;
    this.keyGeneration++;
  }
}

export const testMarkets = {
  items: [
    {
      code: 'ET',
      name: 'Ethiopia',
      defaultCurrency: { code: 'ETB', exponent: 2, name: 'Ethiopian Birr' },
      languages: [
        { code: 'am', name: 'Amharic', script: 'Ethi' },
        { code: 'en', name: 'English', script: 'Latn' },
      ],
      timeZone: 'Africa/Addis_Ababa',
    },
  ],
};

/** A minimal fetch Response, independent of the test environment's fetch implementation. */
export function jsonResponse(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  const lower = Object.fromEntries(Object.entries(headers).map(([name, value]) => [name.toLowerCase(), value]));
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: (name: string) => lower[name.toLowerCase()] ?? null },
    json: async () => (typeof body === 'string' ? JSON.parse(body) : body),
  } as unknown as Response;
}

export interface TestServices extends AppServices {
  readonly store: MemoryCacheStore;
  readonly cipher: TestCipher;
  readonly secureStore: MemorySecureStore;
  readonly preferenceStore: MemoryPreferenceStore;
  readonly fetch: jest.Mock;
}

export function createTestServices(
  options: { isDevelopment?: boolean; now?: () => Date; fetch?: jest.Mock; apiConfig?: ApiConfigResult } = {},
): TestServices {
  const now = options.now ?? (() => new Date('2026-12-24T05:00:00Z'));
  const store = new MemoryCacheStore();
  const cipher = new TestCipher();
  const secureStore = new MemorySecureStore();
  const preferenceStore = new MemoryPreferenceStore();
  const fetch = options.fetch ?? jest.fn(async () => jsonResponse(200, testMarkets));
  const apiConfig: ApiConfigResult = options.apiConfig ?? {
    ok: true,
    config: { baseUrl: 'https://api.example.test', market: 'ET' },
  };
  return {
    api: apiConfig.ok
      ? createApiClient({ config: apiConfig.config, fetch: fetch as unknown as typeof globalThis.fetch, sleep: async () => undefined })
      : null,
    apiConfig,
    cache: new OfflineCache({ store, cipher, now }),
    sessions: new SessionStore(secureStore, options.isDevelopment ?? true, now),
    preferences: preferenceStore,
    now,
    store,
    cipher,
    secureStore,
    preferenceStore,
    fetch,
  };
}
