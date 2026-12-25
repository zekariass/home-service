// The release gate is wired to __DEV__: with __DEV__ false (every release build), the real
// device services offer no placeholder sign-in and accept only an https API. jest-expo sets
// __DEV__ to true, so these tests switch it off and call the real wiring.
import { buildApiConfig } from '@/config/api-config';
import { createDeviceServices } from '@/services/device-services';

jest.mock('expo-sqlite', () => ({ openDatabaseAsync: jest.fn() }));
jest.mock('expo-secure-store', () => ({
  WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'WHEN_UNLOCKED_THIS_DEVICE_ONLY',
  getItemAsync: jest.fn(async () => null),
  setItemAsync: jest.fn(async () => undefined),
  deleteItemAsync: jest.fn(async () => undefined),
}));
jest.mock('expo-crypto', () => ({ randomUUID: () => '0b7c2d3e-4f5a-4b6c-8d7e-9f0a1b2c3d4e' }));

const runtime = globalThis as unknown as { __DEV__: boolean };
const original = { dev: runtime.__DEV__, baseUrl: process.env.EXPO_PUBLIC_API_BASE_URL, market: process.env.EXPO_PUBLIC_MARKET };

function restoreEnv(name: 'EXPO_PUBLIC_API_BASE_URL' | 'EXPO_PUBLIC_MARKET', value: string | undefined) {
  if (value === undefined) {
    delete process.env[name];
  } else {
    process.env[name] = value;
  }
}

afterEach(() => {
  runtime.__DEV__ = original.dev;
  restoreEnv('EXPO_PUBLIC_API_BASE_URL', original.baseUrl);
  restoreEnv('EXPO_PUBLIC_MARKET', original.market);
});

describe('device services in a release build (__DEV__ false)', () => {
  beforeEach(() => {
    runtime.__DEV__ = false;
    process.env.EXPO_PUBLIC_MARKET = 'ET';
  });

  it('offer no placeholder sign-in, and refuse to start one', async () => {
    process.env.EXPO_PUBLIC_API_BASE_URL = 'https://api.example.test';

    const services = createDeviceServices();

    expect(services.sessions.placeholderSignInAvailable).toBe(false);
    await expect(services.sessions.startDevelopmentPlaceholder()).rejects.toThrow();
  });

  it('refuse a plain http API address', () => {
    process.env.EXPO_PUBLIC_API_BASE_URL = 'http://10.0.2.2:8080';

    expect(buildApiConfig()).toEqual({ ok: false, reason: 'insecure-base-url' });
    const services = createDeviceServices();
    expect(services.api).toBeNull();
    expect(services.apiConfig).toEqual({ ok: false, reason: 'insecure-base-url' });
  });

  it('accept an https API address', () => {
    process.env.EXPO_PUBLIC_API_BASE_URL = 'https://api.example.test';

    expect(createDeviceServices().api).not.toBeNull();
  });
});

describe('device services in a development build (__DEV__ true)', () => {
  it('offer the placeholder sign-in and accept the emulator http address', () => {
    runtime.__DEV__ = true;
    process.env.EXPO_PUBLIC_API_BASE_URL = 'http://10.0.2.2:8080';

    const services = createDeviceServices();

    expect(services.sessions.placeholderSignInAvailable).toBe(true);
    expect(services.apiConfig.ok).toBe(true);
  });
});
