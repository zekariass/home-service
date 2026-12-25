// Memory versions of the app's services for tests. Nothing here touches a device API.
import { createApiClient } from '@/api/client';
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache, type CacheCipher } from '@/cache/offline-cache';
import type { ApiConfigResult } from '@/config/api-config';
import { MemoryPreferenceStore } from '@/preferences/preferences';
import type { AppServices } from '@/services/app-services';
import { AccessTokens } from '@/session/access-tokens';
import { createAuthorizedApi } from '@/session/authorized-api';
import { DeviceIdentity } from '@/session/device-id';
import { Installation, INSTALLATION_ID_KEY } from '@/session/installation';
import { SECURE_STORE_KEYS } from '@/session/secure-keys';
import { MemorySecureStore } from '@/session/secure-store';
import { SessionStore } from '@/session/session-store';
import { SessionWipe } from '@/session/session-wipe';

/** A short, stable digest of a string, so a test payload names its associated data without containing it. */
function digest(text: string): string {
  let hash = 5381;
  for (const char of text) {
    hash = ((hash * 33) ^ (char.codePointAt(0) ?? 0)) >>> 0;
  }
  return hash.toString(36);
}

/**
 * A stand-in for AES-GCM: reversible, keyed, bound to its associated data, and never stores the
 * plaintext as it is. A payload written under one key, or for another row, does not decrypt.
 */
export class TestCipher implements CacheCipher {
  keyGeneration = 1;
  destroyed = 0;

  async encrypt(plaintext: string, associatedData: string): Promise<string> {
    const reversed = Array.from(plaintext).reverse().join('');
    return `k${this.keyGeneration}:${digest(associatedData)}:${encodeURIComponent(reversed)}`;
  }

  async decrypt(payload: string, associatedData: string): Promise<string> {
    const prefix = `k${this.keyGeneration}:${digest(associatedData)}:`;
    if (!payload.startsWith(prefix)) {
      throw new Error('Wrong key or associated data');
    }
    return Array.from(decodeURIComponent(payload.slice(prefix.length))).reverse().join('');
  }

  async destroyKey(): Promise<void> {
    this.destroyed++;
    this.keyGeneration++;
  }

  async discardUnusableKey(onDiscarded: () => Promise<void>): Promise<void> {
    await this.destroyKey();
    await onDiscarded();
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

/** The catalogue's services (catalogue.yaml ServiceSummaryList). Fake and illustrative. */
export const testServices = {
  items: [
    {
      code: 'house-cleaning',
      categoryCode: 'cleaning',
      riskTier: 'standard',
      models: ['ONE_TIME_VISIT', 'RECURRING_PLAN'],
      illustrative: true,
      texts: [
        { language: 'am', name: 'የቤት ጽዳት', description: 'ለማሳያ የቀረበ አገልግሎት።' },
        { language: 'en', name: 'House cleaning', description: 'Illustrative sample service.' },
      ],
    },
  ],
};

/** Ethiopia's address fields (markets.yaml AddressSchema), as the seed has them. */
export const testAddressSchema = {
  fields: [
    { key: 'location', inputType: 'LOCATION', required: true, maxLength: 64, labels: [{ language: 'en', text: 'Location' }, { language: 'am', text: 'አካባቢ' }] },
    { key: 'house_number', inputType: 'TEXT', required: false, maxLength: 32, labels: [{ language: 'en', text: 'House number' }, { language: 'am', text: 'የቤት ቁጥር' }] },
    { key: 'landmark', inputType: 'TEXT', required: false, maxLength: 200, labels: [{ language: 'en', text: 'Landmark' }, { language: 'am', text: 'መለያ ቦታ' }] },
  ],
};

/** Public reference data the screens load, by path; undefined for anything else. */
export function referenceAnswer(path: string): unknown {
  if (path === '/api/v1/markets') return testMarkets;
  if (path === '/api/v1/markets/ET/catalogue/services') return testServices;
  if (path === '/api/v1/markets/ET/address-schema') return testAddressSchema;
  return undefined;
}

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

/** Answers the reference-data path the shell reads (the markets list), like the contract mock does. */
export function referenceDataFetch(): jest.Mock {
  return jest.fn(async (url: string) => {
    const answer = referenceAnswer(new URL(url).pathname);
    if (answer !== undefined) {
      return jsonResponse(200, answer);
    }
    return jsonResponse(404, { title: 'Not Found', status: 404 });
  });
}

export interface TestServices extends AppServices {
  readonly store: MemoryCacheStore;
  readonly cipher: TestCipher;
  readonly secureStore: MemorySecureStore;
  readonly preferenceStore: MemoryPreferenceStore;
  readonly fetch: jest.Mock;
}

export function createTestServices(
  options: {
    isDevelopment?: boolean;
    now?: () => Date;
    fetch?: jest.Mock;
    apiConfig?: ApiConfigResult;
    /** False starts as a fresh install (no first-run marker yet). */
    installed?: boolean;
    /** Milliseconds one attempt may take (the throttled-network tests make it short). */
    timeoutMs?: number;
    /** Waits between attempts; no wait by default. */
    sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  } = {},
): TestServices {
  const now = options.now ?? (() => new Date('2026-12-24T05:00:00Z'));
  const store = new MemoryCacheStore();
  const cipher = new TestCipher();
  const secureStore = new MemorySecureStore();
  const preferenceStore = new MemoryPreferenceStore();
  if (options.installed ?? true) {
    preferenceStore.values.set(INSTALLATION_ID_KEY, '0b7c2d3e-0000-4000-8000-000000000001');
  }
  const fetch = options.fetch ?? referenceDataFetch();
  const apiConfig: ApiConfigResult = options.apiConfig ?? {
    ok: true,
    config: { baseUrl: 'https://api.example.test', market: 'ET' },
  };
  const cache = new OfflineCache({ store, cipher, now });
  const isDevelopment = options.isDevelopment ?? true;
  const sessions = new SessionStore(secureStore, isDevelopment, now);
  const api = apiConfig.ok
    ? createApiClient({
        config: apiConfig.config,
        fetch: fetch as unknown as typeof globalThis.fetch,
        sleep: options.sleep ?? (async () => undefined),
        timeoutMs: options.timeoutMs,
        newCorrelationId: () => 'test-correlation-id',
      })
    : null;
  let deviceIds = 0;
  let ids = 0;
  const device = new DeviceIdentity({ secureStore, newId: () => `test-device-${++deviceIds}` });
  const accessTokens = new AccessTokens({ api, sessions, device, now });
  const services: TestServices = {
    api,
    apiConfig,
    cache,
    sessions,
    preferences: preferenceStore,
    sessionWipe: new SessionWipe({ sessions, cache, preferences: preferenceStore, secureStore }),
    installation: new Installation({
      preferences: preferenceStore,
      secureStore,
      secureKeys: SECURE_STORE_KEYS,
      newId: () => '0b7c2d3e-0000-4000-8000-000000000002',
      onWiped: () => device.forget(),
    }),
    device,
    accessTokens,
    authorizedApi: api === null ? null : createAuthorizedApi(api, accessTokens),
    newId: () => `0b7c2d3e-0000-4000-8000-${String(++ids).padStart(12, '0')}`,
    isDevelopment,
    now,
    store,
    cipher,
    secureStore,
    preferenceStore,
    fetch,
  };
  return services;
}
