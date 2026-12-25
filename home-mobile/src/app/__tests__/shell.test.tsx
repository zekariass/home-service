// The navigation shell, rendered with the app's real routes (src/app) and memory mockServices.
// Proves: the welcome screen with the language switch and the city from the API, Amharic set in
// the Ethiopic font, the five tabs, home's categories from the catalogue API (with the market in
// the path and the X-Market header), the shared loading, empty, error and offline states, the
// signed-out shell, the placeholder sign-in (development builds only) with its error message, and
// sign-out. Phone sign-in and the account screens are in sign-in.test.tsx and account.test.tsx.
import { act, fireEvent, renderRouter, screen, waitFor } from 'expo-router/testing-library';
import { AppState, StyleSheet, type AppStateStatus, type NativeEventSubscription, type TextStyle } from 'react-native';

import { categoriesResource, citiesResource, marketResource } from '@/markets/reference-data';
import type { NetworkStatus } from '@/network/network-status';
import { SESSION_KEY } from '@/session/session-store';
import { WIPE_PENDING_KEY } from '@/session/session-wipe';
import {
  createTestServices,
  jsonResponse,
  referenceDataFetch,
  testCategories,
  testCities,
  testMarket,
  type TestServices,
} from '@/test/test-services';

let mockServices: TestServices;
let mockNetwork: NetworkStatus = 'online';

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => mockNetwork }));

const CITY_ID = testCities.items[0].id;

/** A returning customer: welcome done, a city chosen, the language as given. */
async function returning(locale: 'en' | 'am' = 'am') {
  await mockServices.preferenceStore.set('welcome-done', 'true');
  await mockServices.preferenceStore.set('city-id', CITY_ID);
  await mockServices.preferenceStore.set('locale', locale);
}

async function signInPlaceholder() {
  await mockServices.secureStore.set(SESSION_KEY, JSON.stringify({ kind: 'development-placeholder', startedAt: '2026-12-24T05:00:00Z' }));
}

function fontFamilyOf(text: ReturnType<typeof screen.getByText>): string | undefined {
  return (StyleSheet.flatten(text.props.style) as TextStyle).fontFamily;
}

// Loading the route modules and everything they import takes several seconds once per file
// (longer on a busy runner, with Jest's other workers); do it here, not inside the first test.
beforeAll(() => {
  /* eslint-disable @typescript-eslint/no-require-imports */
  require('../_layout');
  require('../welcome');
  require('../city');
  require('../sign-in/_layout');
  require('../sign-in/index');
  require('../sign-in/code');
  require('../sign-in/paused');
  require('../account/_layout');
  require('../account/details');
  require('../account/settings');
  require('../account/addresses');
  require('../account/address-pin');
  require('../account/address-form');
  require('../(tabs)/_layout');
  require('../(tabs)/index');
  require('../(tabs)/bookings');
  require('../(tabs)/payments');
  require('../(tabs)/support');
  require('../(tabs)/profile');
  /* eslint-enable @typescript-eslint/no-require-imports */
}, 120_000);

beforeEach(() => {
  mockServices = createTestServices();
  mockNetwork = 'online';
});

describe('customer app shell', () => {
  it('first launch: the welcome screen, each language in its own script, English selected', async () => {
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('Trusted help at home, arranged for you')).toBeOnTheScreen();
    expect(screen).toHavePathname('/welcome');
    expect(screen.getByText('home-service')).toBeOnTheScreen();
    // No vetting or training claim until the copy is approved (Q27; security review of PR #65).
    expect(screen.getByText('We assign a provider and take care of the details. You choose the service and pay in the app.')).toBeOnTheScreen();
    expect(fontFamilyOf(screen.getByText('አማርኛ'))).toBe('Menbere_600SemiBold');
    expect(fontFamilyOf(screen.getByText('English'))).toBe('Figtree_600SemiBold');
    expect(screen.getByTestId('language-en')).toBeSelected();
    expect(screen.getByText('Choose your city')).toBeOnTheScreen();
  });

  it('switching to Amharic renders the screen in Amharic, in the Ethiopic font, and keeps the choice', async () => {
    await renderRouter('./src/app', { initialUrl: '/' });

    await fireEvent.press(await screen.findByTestId('language-am'));

    const title = await screen.findByText('ታማኝ የቤት እገዛ፣ ለእርስዎ የተዘጋጀ');
    expect(fontFamilyOf(title)).toBe('Menbere_600SemiBold');
    expect(fontFamilyOf(screen.getByText('ይጀምሩ'))).toBe('Menbere_600SemiBold');
    // English stays in its own script on the switch.
    expect(fontFamilyOf(screen.getByText('English'))).toBe('Figtree_600SemiBold');
    await waitFor(() => expect(mockServices.preferenceStore.values.get('locale')).toBe('am'));
    // Each card's spoken label is one message in the card's own language (Amharic separator ፣).
    expect(screen.getByLabelText('አማርኛ፣ መተግበሪያውን በአማርኛ')).toBeOnTheScreen();
    expect(screen.getByLabelText('English, Use the app in English')).toBeOnTheScreen();
  });

  it('the city chip opens the cities from the API; the choice shows with the market currency', async () => {
    await renderRouter('./src/app', { initialUrl: '/' });

    await fireEvent.press(await screen.findByTestId('market-chip'));
    await fireEvent.press(await screen.findByTestId(`city-${CITY_ID}`));

    expect(await screen.findByText('Addis Ababa · ETB')).toBeOnTheScreen();
    expect(screen).toHavePathname('/welcome');
    await waitFor(() => expect(mockServices.preferenceStore.values.get('city-id')).toBe(CITY_ID));
  });

  it('"Get started" opens Home with the categories of the market from the catalogue API', async () => {
    await renderRouter('./src/app', { initialUrl: '/' });

    await fireEvent.press(await screen.findByTestId('get-started'));

    expect(await screen.findByText('Cleaning')).toBeOnTheScreen();
    expect(screen).toHavePathname('/');
    expect(screen.getByText('Illustrative: sample services for testing, not a real offer yet.')).toBeOnTheScreen();
    await waitFor(() => expect(mockServices.preferenceStore.values.get('welcome-done')).toBe('true'));
    const call = mockServices.fetch.mock.calls.find(([url]) => String(url).endsWith('/catalogue/categories')) as [string, RequestInit];
    expect(call[0]).toBe('https://api.example.test/api/v1/markets/ET/catalogue/categories');
    expect(call[1].headers).toMatchObject({ 'X-Market': 'ET', 'X-Correlation-Id': 'test-correlation-id' });
  });

  it('Home in Amharic: the five tabs, the category name from the API, all in the Ethiopic font', async () => {
    await returning('am');
    await renderRouter('./src/app', { initialUrl: '/' });

    const category = await screen.findByText('ጽዳት');
    expect(fontFamilyOf(category)).toBe('Menbere_600SemiBold');
    expect(screen.getByText('አዲስ አበባ · ETB')).toBeOnTheScreen();
    expect(fontFamilyOf(screen.getByText('እንዴት እንደሚሠራ'))).toBe('Menbere_600SemiBold');
    for (const label of ['ቀጠሮዎች', 'ክፍያዎች', 'እገዛ', 'መገለጫ']) {
      expect(screen.getByRole('tab', { name: label })).toBeOnTheScreen();
    }
    expect(screen.getByRole('tab', { name: 'መነሻ' })).toBeSelected();
  });

  it('Home shows the loading skeleton until the categories arrive', async () => {
    let answer: (response: Response) => void = () => undefined;
    const reference = referenceDataFetch();
    mockServices = createTestServices({
      fetch: jest.fn((url: string) =>
        url.endsWith('/catalogue/categories') ? new Promise<Response>((resolve) => (answer = resolve)) : reference(url),
      ),
    });
    await returning('en');
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByTestId('loading-skeleton')).toBeOnTheScreen();
    expect(screen.getByRole('tab', { name: 'Home' })).toBeOnTheScreen(); // never hidden while loading

    answer(jsonResponse(200, testCategories));
    expect(await screen.findByText('Cleaning')).toBeOnTheScreen();
    expect(screen.queryByTestId('loading-skeleton')).toBeNull();
  });

  it('Home: an empty catalogue says what will appear', async () => {
    const reference = referenceDataFetch();
    mockServices = createTestServices({
      fetch: jest.fn(async (url: string) => (url.endsWith('/catalogue/categories') ? jsonResponse(200, { items: [] }) : reference(url))),
    });
    await returning('en');
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('No services yet')).toBeOnTheScreen();
    expect(screen.getByText('Services show here once they open in your market.')).toBeOnTheScreen();
  });

  it('Home: an error with nothing saved shows the error state with its reference, and retry loads', async () => {
    const reference = referenceDataFetch();
    let failing = true;
    mockServices = createTestServices({
      fetch: jest.fn(async (url: string) =>
        url.endsWith('/catalogue/categories') && failing
          ? jsonResponse(500, { title: 'Internal Server Error', status: 500, correlationId: 'ref-42' })
          : reference(url),
      ),
    });
    await returning('am');
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('ይህንን መጫን አልቻልንም')).toBeOnTheScreen();
    expect(screen.getByText('የስህተት ማጣቀሻ ref-42 (ለእገዛ ቡድኑ ያጋሩ)')).toBeOnTheScreen();

    failing = false;
    await fireEvent.press(screen.getByTestId('retry'));
    expect(await screen.findByText('ጽዳት')).toBeOnTheScreen();
  });

  it('Home offline: shows the saved categories and the offline banner, without a request', async () => {
    await returning('en');
    await mockServices.cache.write(categoriesResource, 'ET', testCategories);
    await mockServices.cache.write(citiesResource, 'ET', testCities);
    await mockServices.cache.write(marketResource, 'ET', testMarket);
    mockNetwork = 'offline';
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('Cleaning')).toBeOnTheScreen();
    expect(screen.getByText('You are offline')).toBeOnTheScreen();
    expect(screen.getByText('Addis Ababa · ETB')).toBeOnTheScreen();
    expect(mockServices.fetch).not.toHaveBeenCalled();
  });

  it('a development build without an API address says what to set, and offers no retry', async () => {
    mockServices = createTestServices({ apiConfig: { ok: false, reason: 'missing-base-url' } });
    await returning('en');
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('This version of the app cannot connect yet. Please update the app or try again later.')).toBeOnTheScreen();
    expect(screen.getByText(/set EXPO_PUBLIC_API_BASE_URL/)).toBeOnTheScreen();
    expect(screen.queryByTestId('retry')).toBeNull();
  });

  it('a release build without an API address names no environment variable', async () => {
    mockServices = createTestServices({ apiConfig: { ok: false, reason: 'missing-base-url' }, isDevelopment: false });
    await returning('am');
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('ይህ የመተግበሪያው ስሪት ገና መገናኘት አይችልም። እባክዎ መተግበሪያውን ያዘምኑ ወይም ቆይተው ይሞክሩ።')).toBeOnTheScreen();
    expect(screen.queryByText(/EXPO_PUBLIC/)).toBeNull();
  });

  it('signed out: the account tabs say what signing in shows, and offer sign-in', async () => {
    await returning('en');
    await renderRouter('./src/app', { initialUrl: '/bookings' });

    expect(await screen.findByText('Sign in to see your bookings and visits.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('signed-out-sign-in'));
    expect(await screen.findByText('What is your phone number?')).toBeOnTheScreen();
    expect(screen).toHavePathname('/sign-in');
  });

  it('development build: the placeholder sign-in signs in, and the tabs show their empty states', async () => {
    await returning('en');
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    await fireEvent.press(await screen.findByTestId('placeholder-sign-in'));

    expect(await screen.findByText('Cleaning')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(true);
    await fireEvent.press(screen.getByRole('tab', { name: 'Bookings' }));
    expect(await screen.findByText('No bookings yet')).toBeOnTheScreen();
    expect(screen.getByTestId('book-service')).toBeOnTheScreen();
  });

  it('sign-in says why it failed while the last session cannot be wiped, and lets the customer retry', async () => {
    await returning('en');
    await mockServices.preferenceStore.set(WIPE_PENDING_KEY, 'true');
    const failing = jest.spyOn(mockServices.secureStore, 'delete').mockRejectedValue(new Error('keystore unavailable'));
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    await fireEvent.press(await screen.findByTestId('placeholder-sign-in'));
    expect(await screen.findByTestId('placeholder-failed')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);

    failing.mockRestore();
    await fireEvent.press(screen.getByTestId('placeholder-sign-in'));
    expect(await screen.findByText('Cleaning')).toBeOnTheScreen();
  });

  it('release build: phone sign-in only, without the development placeholder', async () => {
    mockServices = createTestServices({ isDevelopment: false });
    await returning('am');
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    expect(await screen.findByTestId('phone-input')).toBeOnTheScreen();
    expect(screen.queryByTestId('placeholder-sign-in')).toBeNull();
    expect(screen.queryByText(/development/i)).toBeNull();
  });

  it('sign-out ends the session and wipes the cache; the language and city stay', async () => {
    await returning('en');
    await signInPlaceholder();
    await renderRouter('./src/app', { initialUrl: '/' });
    expect(await screen.findByText('Cleaning')).toBeOnTheScreen();
    expect(mockServices.store.rows.size).toBeGreaterThan(0);

    await fireEvent.press(screen.getByRole('tab', { name: 'Profile' }));
    await fireEvent.press(await screen.findByTestId('sign-out'));

    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(mockServices.cipher.destroyed).toBe(1);
    // Everything saved before is gone. The screens still open load their public reference data
    // again (follow-up of PR #65), sealed with the new key.
    expect([...mockServices.store.rows.values()].every((row) => row.payload.startsWith('k2:'))).toBe(true);
    for (const row of mockServices.store.rows.values()) {
      expect(['market', 'cities', 'catalogueCategories']).toContain(row.resource);
    }
    expect(mockServices.preferenceStore.values.get('locale')).toBe('en');
    expect(mockServices.preferenceStore.values.get('city-id')).toBe(CITY_ID);
  });

  it('start-up finishes a sign-out wipe that did not complete, before the session loads', async () => {
    await returning('en');
    await signInPlaceholder();
    await mockServices.preferenceStore.set(WIPE_PENDING_KEY, 'true');
    await renderRouter('./src/app', { initialUrl: '/profile' });

    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(mockServices.preferenceStore.values.has(WIPE_PENDING_KEY)).toBe(false);
  });

  it('start-up loads no session when the wipe flag cannot be read (fails closed)', async () => {
    await returning('en');
    await signInPlaceholder();
    const get = mockServices.preferenceStore.get.bind(mockServices.preferenceStore);
    jest
      .spyOn(mockServices.preferenceStore, 'get')
      .mockImplementation((key) => (key === WIPE_PENDING_KEY ? Promise.reject(new Error('database is locked')) : get(key)));
    await renderRouter('./src/app', { initialUrl: '/profile' });

    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
    expect(screen.queryByTestId('sign-out')).toBeNull();
  });
  // Security review of PR #65, must-fix 1 (a): nothing of the session is used once sign-out starts.
  it('sign-out drops the session at once; the button stays disabled until the wipe is done', async () => {
    await returning('en');
    await signInPlaceholder();
    let finishDestroy: () => void = () => undefined;
    const destroy = mockServices.cipher.destroyKey.bind(mockServices.cipher);
    jest.spyOn(mockServices.cipher, 'destroyKey').mockImplementationOnce(async () => {
      await new Promise<void>((resolve) => (finishDestroy = resolve));
      await destroy();
    });
    await renderRouter('./src/app', { initialUrl: '/profile' });

    await fireEvent.press(await screen.findByTestId('sign-out'));

    expect(await screen.findByText('Sign in to see your account, addresses and preferences.')).toBeOnTheScreen();
    expect(screen.getByTestId('sign-out')).toBeDisabled();
    expect(mockServices.cache.locked).toBe(true);
    await fireEvent.press(screen.getByRole('tab', { name: 'Bookings' }));
    expect(await screen.findByText('Sign in to see your bookings and visits.')).toBeOnTheScreen();

    await act(async () => finishDestroy());
    await fireEvent.press(screen.getByRole('tab', { name: 'Profile' }));
    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();
    expect(mockServices.cache.locked).toBe(false);
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);
  });

  it('re-checks the session when the app becomes active after a start that could not read it (iOS, locked phone)', async () => {
    await returning('en');
    await signInPlaceholder();
    const listeners: ((state: AppStateStatus) => void)[] = [];
    jest.spyOn(AppState, 'addEventListener').mockImplementation((type, listener) => {
      if (type === 'change') {
        listeners.push(listener as (state: AppStateStatus) => void);
      }
      return { remove: () => undefined } as NativeEventSubscription;
    });
    const becomeActive = () => act(async () => listeners.forEach((listener) => listener('active')));
    // Started in the background while the phone is locked: the Keychain cannot be read.
    const locked = jest.spyOn(mockServices.secureStore, 'get').mockRejectedValue(new Error('User interaction is not allowed'));
    await renderRouter('./src/app', { initialUrl: '/profile' });
    expect(await screen.findByTestId('profile-sign-in')).toBeOnTheScreen();

    await becomeActive(); // still locked: still signed out (fail closed)
    expect(screen.getByTestId('profile-sign-in')).toBeOnTheScreen();

    locked.mockRestore(); // unlocked
    await becomeActive();
    expect(await screen.findByTestId('sign-out')).toBeOnTheScreen();
  });
});
