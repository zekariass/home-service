// Phone sign-in and the session, with the app's real routes and the fake backend
// (src/test/fake-backend.ts: identity's rotation, reuse detection and device binding; the
// customer account of customer.yaml).
// Proves: sign-in with the SMS code (the phone masked), the wrong-code, rate-limit and paused
// states with Retry-After, "a stolen refresh token is refused after rotation" signing the app
// out with its wipe, the account binding at sign-in, at start-up and at sign-out (follow-up of
// PR #65), and that the active-app re-check never overrides a sign-in or sign-out made meanwhile.
import { act, fireEvent, renderRouter, screen, waitFor } from 'expo-router/testing-library';
import { AppState, type AppStateStatus, type NativeEventSubscription } from 'react-native';

import type { NetworkStatus } from '@/network/network-status';
import { DEVICE_ID_KEY } from '@/session/device-id';
import { SESSION_KEY, type CustomerSession } from '@/session/session-store';
import { WIPE_PENDING_KEY } from '@/session/session-wipe';
import { FAKE_ACCOUNT_ID, FAKE_CODE, FakeBackend } from '@/test/fake-backend';
import { createTestServices, testCities, type TestServices } from '@/test/test-services';

let mockServices: TestServices;
let mockNetwork: NetworkStatus = 'online';
let backend: FakeBackend;

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => mockNetwork }));

const NOW = new Date('2026-12-24T05:00:00Z');
const MASKED = '+251 ••• ••• 012';

beforeAll(() => {
  /* eslint-disable @typescript-eslint/no-require-imports */
  require('../_layout');
  require('../sign-in/_layout');
  require('../sign-in/index');
  require('../sign-in/code');
  require('../sign-in/paused');
  require('../account/_layout');
  require('../(tabs)/_layout');
  require('../(tabs)/index');
  require('../(tabs)/profile');
  /* eslint-enable @typescript-eslint/no-require-imports */
}, 120_000);

beforeEach(async () => {
  backend = new FakeBackend(() => NOW);
  mockServices = createTestServices({ fetch: backend.fetch, now: () => NOW, isDevelopment: false });
  mockNetwork = 'online';
  await mockServices.preferenceStore.set('welcome-done', 'true');
  await mockServices.preferenceStore.set('city-id', testCities.items[0].id);
  await mockServices.preferenceStore.set('locale', 'en');
});

afterEach(() => jest.restoreAllMocks());

async function enterPhone(phone = '0900000012') {
  await fireEvent.changeText(await screen.findByTestId('phone-input'), phone);
  await fireEvent.press(screen.getByTestId('send-code'));
}

async function enterCode(code: string) {
  await fireEvent.changeText(await screen.findByTestId('otp-input'), code);
  await fireEvent.press(screen.getByTestId('verify-code'));
}

async function signIn() {
  await renderRouter('./src/app', { initialUrl: '/profile' });
  await fireEvent.press(await screen.findByTestId('profile-sign-in'));
  await enterPhone();
  await enterCode(FAKE_CODE);
  expect(await screen.findByTestId('profile-phone')).toHaveTextContent(MASKED);
}

const stored = () => JSON.parse(mockServices.secureStore.values.get(SESSION_KEY) ?? 'null') as CustomerSession | null;

describe('phone sign-in', () => {
  it('signs in with the SMS code: the refresh token in secure storage, the access token in memory only, the phone masked', async () => {
    await renderRouter('./src/app', { initialUrl: '/profile' });
    await fireEvent.press(await screen.findByTestId('profile-sign-in'));
    await enterPhone();

    expect(await screen.findByTestId('code-sent-to')).toHaveTextContent(`Sent by SMS to ${MASKED}.`);
    const challenge = backend.requests.find((request) => request.path === '/api/v1/auth/otp/challenges');
    expect(challenge?.body).toEqual({ phoneNumber: '+251900000012', accountType: 'CUSTOMER', language: 'en' });
    expect(challenge?.headers['x-market']).toBe('ET');

    await enterCode(FAKE_CODE);

    expect(await screen.findByTestId('profile-phone')).toHaveTextContent(MASKED);
    expect(screen).toHavePathname('/profile');
    const verification = backend.requests.find((request) => request.path === '/api/v1/auth/otp/verifications');
    expect(verification?.body).toMatchObject({ code: FAKE_CODE, deviceId: 'test-device-1' });
    expect(stored()).toMatchObject({ kind: 'customer', accountId: FAKE_ACCOUNT_ID, refreshToken: backend.issuedRefreshTokens[0] });
    // No access token anywhere in storage: secure storage, preferences or the cache.
    const everything = [...mockServices.secureStore.values.values(), ...mockServices.preferenceStore.values.values(), ...[...mockServices.store.rows.values()].map((row) => JSON.stringify(row))];
    expect(everything.some((value) => value.includes('access-'))).toBe(false);
    // The phone number is in no storage either.
    expect(everything.some((value) => value.includes('900000012'))).toBe(false);
  });

  it('a wrong code says so next to the code; after too many the sign-in is paused for the Retry-After', async () => {
    await renderRouter('./src/app', { initialUrl: '/sign-in' });
    await enterPhone();

    await enterCode('111111');
    expect(await screen.findByTestId('code-error')).toHaveTextContent('That code is not right. Check the latest SMS and try again.');
    await enterCode('222222');
    await screen.findByTestId('code-error');
    await enterCode('333333');

    expect(await screen.findByTestId('paused-title')).toHaveTextContent('Sign-in is paused for now');
    expect(screen.getByTestId('paused-body')).toHaveTextContent(/You can try again in 15 minutes\./);
    expect(stored()).toBeNull();
  });

  it('too many codes asked for: says how long to wait, from Retry-After', async () => {
    backend.lockAfterWrongCodes = 0; // the phone is locked: no new code
    backend.lockSeconds = 90;
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    await enterPhone();

    expect(await screen.findByText('Too many codes were asked for. Try again in 2 minutes.')).toBeOnTheScreen();
    expect(screen).toHavePathname('/sign-in');
  });

  it('a number that cannot be one is caught before any request', async () => {
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    await enterPhone('12ab');

    expect(await screen.findByTestId('phone-error')).toHaveTextContent('Enter a valid phone number.');
    expect(backend.requests.filter((request) => request.path.startsWith('/api/v1/auth'))).toHaveLength(0);
  });

  it('the resend waits for resendAvailableAt', async () => {
    await renderRouter('./src/app', { initialUrl: '/sign-in' });
    await enterPhone();

    expect(await screen.findByTestId('resend-countdown')).toHaveTextContent('You can ask for a new code in 60 seconds.');
    expect(screen.queryByTestId('resend-code')).toBeNull();
  });
});

describe('sign-in and the pending wipes (S1 of the PR #71 review)', () => {
  it('runs the fresh-install wipe before reading the device ID, so the session is bound to the ID that stays', async () => {
    backend = new FakeBackend(() => NOW);
    mockServices = createTestServices({ fetch: backend.fetch, now: () => NOW, isDevelopment: false, installed: false });
    await mockServices.preferenceStore.set('welcome-done', 'true');
    await mockServices.preferenceStore.set('city-id', testCities.items[0].id);
    await mockServices.preferenceStore.set('locale', 'en');
    await mockServices.secureStore.set(DEVICE_ID_KEY, 'old-install-device'); // left in the iOS Keychain
    // The start-up wipe of the earlier install fails once (the Keychain is busy): no session yet.
    jest.spyOn(mockServices.secureStore, 'delete').mockRejectedValueOnce(new Error('keychain busy'));
    await renderRouter('./src/app', { initialUrl: '/profile' });
    await fireEvent.press(await screen.findByTestId('profile-sign-in'));

    await enterPhone();
    await enterCode(FAKE_CODE);

    expect(await screen.findByTestId('profile-phone')).toBeOnTheScreen();
    const verification = backend.requests.find((request) => request.path === '/api/v1/auth/otp/verifications');
    const sent = (verification?.body as { deviceId: string }).deviceId;
    expect(sent).not.toBe('old-install-device');
    expect(mockServices.secureStore.values.get(DEVICE_ID_KEY)).toBe(sent); // what the next start sends
  });

  it('spends no code while the last sign-out wipe cannot finish', async () => {
    await mockServices.preferenceStore.set(WIPE_PENDING_KEY, 'true');
    jest.spyOn(mockServices.secureStore, 'delete').mockRejectedValue(new Error('keystore unavailable'));
    await renderRouter('./src/app', { initialUrl: '/sign-in' });
    await enterPhone();

    await enterCode(FAKE_CODE);

    expect(await screen.findByText('We could not sign you in')).toBeOnTheScreen();
    expect(backend.requests.some((request) => request.path === '/api/v1/auth/otp/verifications')).toBe(false);
  });
});

describe('a stolen refresh token', () => {
  it('is refused after rotation: the server revokes the session, and the app signs out, wipes and says why', async () => {
    backend.accessSeconds = 1; // expired at once (the 30 s margin): every request refreshes first
    await signIn();
    // The app has rotated (the profile and addresses loaded with a refreshed token).
    await waitFor(() => expect(backend.issuedRefreshTokens.length).toBeGreaterThan(1));
    const stolen = backend.issuedRefreshTokens[0];
    expect(stored()?.refreshToken).not.toBe(stolen);

    // The thief presents the used token: refused, and the whole session is revoked.
    const thief = await mockServices.fetch('https://api.example.test/api/v1/auth/tokens/refresh', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Market': 'ET' },
      body: JSON.stringify({ refreshToken: stolen, deviceId: 'test-device-1' }),
    });
    expect(thief.status).toBe(401);
    expect(backend.sessionRevoked()).toBe(true);

    // The app's next request needs a refresh, which is refused: signed out and wiped.
    const wipe = jest.spyOn(mockServices.sessionWipe, 'run');
    await fireEvent.press(screen.getByTestId('profile-details'));

    expect(await screen.findByTestId('session-refused')).toBeOnTheScreen();
    expect(screen.getByText('You were signed out')).toBeOnTheScreen();
    expect(screen).toHavePathname('/profile');
    await waitFor(() => expect(wipe).toHaveBeenCalled());
    await waitFor(() => expect(stored()).toBeNull());
    expect(mockServices.accessTokens.session).toBeNull();
    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
  });
});

describe('the account binding (follow-up of PR #65)', () => {
  it('is set at sign-in, before the account screens render, and reset at sign-out', async () => {
    const bind = jest.spyOn(mockServices.cache, 'setAccount');
    await signIn();

    expect(bind).toHaveBeenLastCalledWith(FAKE_ACCOUNT_ID);
    expect(mockServices.accessTokens.session?.accountId).toBe(FAKE_ACCOUNT_ID);

    await fireEvent.press(screen.getByTestId('sign-out'));

    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
    expect(bind).toHaveBeenLastCalledWith(null);
    expect(mockServices.accessTokens.session).toBeNull();
    // The server was told too (best effort), with the session's own access token.
    await waitFor(() => expect(backend.requests.some((request) => request.method === 'DELETE' && request.path === '/api/v1/auth/sessions/current')).toBe(true));
    expect(backend.sessionRevoked()).toBe(true);
  });

  it('is set at start-up for the stored session, before the first screen reads the cache', async () => {
    const session: CustomerSession = {
      kind: 'customer',
      refreshToken: 'refresh-stored',
      refreshTokenExpiresAt: '2027-01-23T05:00:00Z',
      sessionId: '0195c0de-0000-7000-8000-0000000000s1',
      accountId: FAKE_ACCOUNT_ID,
    };
    await mockServices.secureStore.set(SESSION_KEY, JSON.stringify(session));
    await mockServices.secureStore.set(DEVICE_ID_KEY, 'test-device-1');
    backend.seedSession(session.sessionId, session.refreshToken, 'test-device-1');
    const bind = jest.spyOn(mockServices.cache, 'setAccount');
    const firstRead = jest.spyOn(mockServices.cache, 'read');

    await renderRouter('./src/app', { initialUrl: '/profile' });
    await screen.findByTestId('sign-out');

    expect(bind).toHaveBeenCalledWith(FAKE_ACCOUNT_ID);
    expect(bind.mock.invocationCallOrder[0]).toBeLessThan(firstRead.mock.invocationCallOrder[0] ?? Number.MAX_SAFE_INTEGER);
    expect(mockServices.accessTokens.session).toMatchObject({ accountId: FAKE_ACCOUNT_ID });
  });
});

describe('the active-app re-check (follow-up of PR #65)', () => {
  function captureAppState() {
    const listeners: ((state: AppStateStatus) => void)[] = [];
    jest.spyOn(AppState, 'addEventListener').mockImplementation((type, listener) => {
      if (type === 'change') {
        listeners.push(listener as (state: AppStateStatus) => void);
      }
      return { remove: () => undefined } as NativeEventSubscription;
    });
    return () => act(async () => listeners.forEach((listener) => listener('active')));
  }

  const OLD: CustomerSession = {
    kind: 'customer',
    refreshToken: 'refresh-old',
    refreshTokenExpiresAt: '2027-01-23T05:00:00Z',
    sessionId: '0195c0de-0000-7000-8000-0000000000s0',
    accountId: '0195c0de-0000-7000-8000-0000000000c9',
  };

  /** Started locked (the stored session unreadable); the re-check's read waits until released. */
  async function startLockedWithSlowRecheck() {
    await mockServices.secureStore.set(SESSION_KEY, JSON.stringify(OLD));
    const becomeActive = captureAppState();
    const locked = jest.spyOn(mockServices.sessions, 'load').mockRejectedValueOnce(new Error('User interaction is not allowed'));
    await renderRouter('./src/app', { initialUrl: '/profile' });
    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
    let release: () => void = () => undefined;
    locked.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          release = () => resolve(OLD);
        }),
    );
    await becomeActive(); // the re-check starts, and waits
    return { release: () => act(async () => release()) };
  }

  it('never overrides a sign-in made while it ran', async () => {
    const { release } = await startLockedWithSlowRecheck();

    await fireEvent.press(screen.getByTestId('profile-sign-in'));
    await enterPhone();
    await enterCode(FAKE_CODE);
    expect(await screen.findByTestId('profile-phone')).toBeOnTheScreen();

    await release(); // the re-check finds the old stored session

    expect(mockServices.accessTokens.session?.accountId).toBe(FAKE_ACCOUNT_ID);
    expect(backend.requests.some((request) => (request.body as { refreshToken?: string } | undefined)?.refreshToken === OLD.refreshToken)).toBe(false);
    expect(screen.getByTestId('profile-phone')).toHaveTextContent(MASKED);
  });

  it('never overrides a sign-out made while it ran', async () => {
    const { release } = await startLockedWithSlowRecheck();

    await fireEvent.press(screen.getByTestId('profile-sign-in'));
    await enterPhone();
    await enterCode(FAKE_CODE);
    await fireEvent.press(await screen.findByTestId('sign-out'));
    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();

    await release();

    expect(mockServices.accessTokens.session).toBeNull();
    expect(screen.getByTestId('profile-sign-in')).toBeOnTheScreen();
    // The old session was never taken up: never refreshed, so not refused either.
    expect(backend.requests.some((request) => (request.body as { refreshToken?: string } | undefined)?.refreshToken === OLD.refreshToken)).toBe(false);
    expect(screen.queryByTestId('session-refused')).toBeNull();
  });
});
