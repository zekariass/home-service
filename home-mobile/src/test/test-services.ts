// Memory versions of the app's services for tests. Nothing here touches a device API.
import { createApiClient } from '@/api/client';
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache, type CacheCipher } from '@/cache/offline-cache';
import type { ApiConfigResult } from '@/config/api-config';
import type { DeviceLocation, LocateResult } from '@/location/device-location';
import type { BrowserOutcome, PaymentBrowser } from '@/payments/browser';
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

/** Obviously fake reference data, in the contract's shapes. */
export const testMarket = {
  code: 'ET',
  name: 'Ethiopia',
  defaultCurrency: { code: 'ETB', exponent: 2, name: 'Ethiopian Birr' },
  languages: [
    { code: 'am', name: 'Amharic', script: 'Ethi' },
    { code: 'en', name: 'English', script: 'Latn' },
  ],
  timeZone: 'Africa/Addis_Ababa',
};

export const testMarkets = { items: [testMarket] };

export const testCities = {
  items: [
    {
      id: '01a2a257-e902-720c-ae6b-21560f08ddbf',
      name: 'Addis Ababa',
      timeZone: 'Africa/Addis_Ababa',
      names: [
        { language: 'am', text: 'አዲስ አበባ' },
        { language: 'en', text: 'Addis Ababa' },
      ],
    },
  ],
};

export const testCategories = {
  items: [
    {
      code: 'cleaning',
      illustrative: true,
      texts: [
        { language: 'am', name: 'ጽዳት', description: 'ለማሳያ የቀረበ፦ የቤት ጽዳት አገልግሎቶች።' },
        { language: 'en', name: 'Cleaning', description: 'Illustrative: home cleaning services.' },
      ],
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

/** Answers the reference-data paths the shell reads, like the contract mock does. */
export function referenceDataFetch(): jest.Mock {
  return jest.fn(async (url: string) => {
    const path = new URL(url).pathname;
    if (path === '/api/v1/markets/ET') {
      return jsonResponse(200, testMarket);
    }
    if (path === '/api/v1/markets/ET/cities') {
      return jsonResponse(200, testCities);
    }
    if (path === '/api/v1/markets/ET/catalogue/categories') {
      return jsonResponse(200, testCategories);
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
  /** What "Use my location" answers next. */
  nextLocation: LocateResult;
  /** The pages the in-app browser opened, in order (a test checks the URL, never a log). */
  readonly opened: string[];
  /** What opening the in-app browser answers next ('opened' is Android's answer). */
  nextBrowserOutcome: BrowserOutcome;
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
    location: { locate: async () => services.nextLocation } satisfies DeviceLocation,
    browser: {
      open: async (url) => {
        services.opened.push(url);
        return services.nextBrowserOutcome;
      },
    } satisfies PaymentBrowser,
    newId: () => `0b7c2d3e-0000-4000-8000-${String(++ids).padStart(12, '0')}`,
    isDevelopment,
    now,
    store,
    cipher,
    secureStore,
    preferenceStore,
    fetch,
    nextLocation: { status: 'denied' },
    opened: [],
    nextBrowserOutcome: 'closed',
  };
  return services;
}
