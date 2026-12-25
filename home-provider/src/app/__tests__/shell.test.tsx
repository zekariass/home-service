// The navigation shell, rendered with the app's real routes (src/app) and memory mockServices.
// Proves: Amharic first, the five tabs, the language switch, the development placeholder sign-in
// (phone sign-in is in sign-in.test.tsx) and sign-out, and the market screen loading from the API and from the offline cache.
import { fireEvent, renderRouter, screen, waitFor } from 'expo-router/testing-library';

import type { NetworkStatus } from '@/network/network-status';
import { SESSION_KEY } from '@/session/session-store';
import { WIPE_PENDING_KEY } from '@/session/session-wipe';
import { createTestServices, jsonResponse, testMarkets, type TestServices } from '@/test/test-services';

let mockServices: TestServices;
let mockNetwork: NetworkStatus = 'online';

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => mockNetwork }));

async function signInPlaceholder() {
  await mockServices.secureStore.set(SESSION_KEY, JSON.stringify({ kind: 'development-placeholder', startedAt: '2026-12-24T05:00:00Z' }));
}

beforeEach(() => {
  mockServices = createTestServices();
  mockNetwork = 'online';
});

describe('provider app shell', () => {
  it('starts signed out on the welcome screen, in Amharic', async () => {
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('ከእኛ ጋር ይሥሩ')).toBeOnTheScreen();
    expect(screen.getByText('ቋንቋ ይምረጡ')).toBeOnTheScreen();
    expect(screen).toHavePathname('/welcome');
    // Each language card is written in its own language.
    expect(screen.getByText('አማርኛ')).toBeOnTheScreen();
    expect(screen.getByText('English')).toBeOnTheScreen();
  });

  it('switches to English and keeps the choice', async () => {
    await renderRouter('./src/app', { initialUrl: '/' });

    await fireEvent.press(await screen.findByText('English'));

    expect(await screen.findByText('Work with us')).toBeOnTheScreen();
    await waitFor(() => expect(mockServices.preferenceStore.values.get('locale')).toBe('en'));
  });

  it('signed in: shows the five tabs in Amharic, Jobs first with its empty state', async () => {
    await signInPlaceholder();
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('እስካሁን ሥራ የለም')).toBeOnTheScreen();
    for (const label of ['ፕሮግራም', 'ገቢ', 'ስልጠና', 'መገለጫ']) {
      expect(screen.getByRole('tab', { name: label })).toBeOnTheScreen();
    }
    expect(screen.getByRole('tab', { name: 'ሥራዎች' })).toBeSelected();

    await fireEvent.press(screen.getByRole('tab', { name: 'ገቢ' }));
    expect(await screen.findByText('እስካሁን ገቢ የለም')).toBeOnTheScreen();
    expect(screen).toHavePathname('/earnings');
  });

  it('shows the offline banner on a tab when the device is offline', async () => {
    await signInPlaceholder();
    mockNetwork = 'offline';
    await renderRouter('./src/app', { initialUrl: '/schedule' });

    expect(await screen.findByText('ከመስመር ውጭ ነዎት')).toBeOnTheScreen();
    expect(screen.getByText('ምንም ፕሮግራም የለም')).toBeOnTheScreen();
  });

  it('development build: the placeholder sign-in opens the tabs', async () => {
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    await fireEvent.press(await screen.findByTestId('placeholder-sign-in'));

    expect(await screen.findByText('እስካሁን ሥራ የለም')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(true);
  });

  it('release build: phone sign-in only, without the development placeholder', async () => {
    mockServices = createTestServices({ isDevelopment: false });
    await renderRouter('./src/app', { initialUrl: '/sign-in' });

    expect(await screen.findByTestId('phone-input')).toBeOnTheScreen();
    expect(screen.queryByTestId('placeholder-sign-in')).toBeNull();
  });

  it('sign-out ends the session, wipes the cache and returns to the welcome screen', async () => {
    await signInPlaceholder();
    await mockServices.cache.write({ name: 'jobDetails', version: 1, maxAgeMs: 60_000 }, 'JB-0001', { fake: true });
    await renderRouter('./src/app', { initialUrl: '/profile' });

    await fireEvent.press(await screen.findByTestId('sign-out'));

    expect(await screen.findByText('ከእኛ ጋር ይሥሩ')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(mockServices.store.rows.size).toBe(0);
    expect(mockServices.cipher.destroyed).toBe(1);
  });

  it('sign-out still wipes the cache and signs out when removing the session fails', async () => {
    await signInPlaceholder();
    await mockServices.cache.write({ name: 'jobDetails', version: 1, maxAgeMs: 60_000 }, 'JB-0001', { fake: true });
    jest.spyOn(mockServices.secureStore, 'delete').mockRejectedValueOnce(new Error('keystore unavailable'));
    await renderRouter('./src/app', { initialUrl: '/profile' });

    await fireEvent.press(await screen.findByTestId('sign-out'));

    expect(await screen.findByText('ከእኛ ጋር ይሥሩ')).toBeOnTheScreen();
    expect(mockServices.store.rows.size).toBe(0);
    expect(mockServices.cipher.destroyed).toBe(1);
    // The session record could not be removed: the wipe stays pending for the next start.
    expect(mockServices.preferenceStore.values.get(WIPE_PENDING_KEY)).toBe('true');
  });

  it('start-up finishes a sign-out wipe that did not complete, before the session loads', async () => {
    await signInPlaceholder();
    await mockServices.cache.write({ name: 'jobDetails', version: 1, maxAgeMs: 60_000 }, 'JB-0001', { fake: true });
    await mockServices.preferenceStore.set(WIPE_PENDING_KEY, 'true');
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('ከእኛ ጋር ይሥሩ')).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(mockServices.store.rows.size).toBe(0);
    expect(mockServices.preferenceStore.values.has(WIPE_PENDING_KEY)).toBe(false);
  });

  it('start-up loads no session while a pending wipe still cannot finish', async () => {
    await signInPlaceholder();
    await mockServices.preferenceStore.set(WIPE_PENDING_KEY, 'true');
    jest.spyOn(mockServices.secureStore, 'delete').mockRejectedValue(new Error('keystore unavailable'));
    await renderRouter('./src/app', { initialUrl: '/' });

    expect(await screen.findByText('ከእኛ ጋር ይሥሩ')).toBeOnTheScreen();
    expect(screen.queryByText('እስካሁን ሥራ የለም')).toBeNull();
  });

  it('market screen: loads the markets from the API and saves them for offline use', async () => {
    await renderRouter('./src/app', { initialUrl: '/market' });

    expect(await screen.findByText('ኢትዮጵያ')).toBeOnTheScreen();
    expect(screen.getByText('ገንዘብ፦ የኢትዮጵያ ብር (ETB)')).toBeOnTheScreen();
    expect(screen.getByText('ቋንቋዎች፦ አማርኛ፣ እንግሊዝኛ')).toBeOnTheScreen();
    const [url, init] = mockServices.fetch.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('https://api.example.test/api/v1/markets');
    expect(init.headers).toMatchObject({ 'X-Market': 'ET' });
    expect(mockServices.store.rows.size).toBe(1);
  });

  it('market screen offline: shows the saved copy without a request', async () => {
    await mockServices.cache.write({ name: 'markets', version: 1, maxAgeMs: 60_000 }, 'active', testMarkets);
    mockNetwork = 'offline';
    await renderRouter('./src/app', { initialUrl: '/market' });

    expect(await screen.findByText('ኢትዮጵያ')).toBeOnTheScreen();
    expect(screen.getByText('ከመስመር ውጭ ነዎት')).toBeOnTheScreen();
    expect(mockServices.fetch).not.toHaveBeenCalled();
  });

  it('market screen: an error with nothing saved shows the error state and its reference', async () => {
    mockServices = createTestServices({
      fetch: jest.fn(async () => jsonResponse(500, { title: 'Internal Server Error', status: 500, correlationId: 'ref-42' })),
    });
    await renderRouter('./src/app', { initialUrl: '/market' });

    expect(await screen.findByText('ይህን መጫን አልቻልንም')).toBeOnTheScreen();
    expect(screen.getByText('የስህተት ማጣቀሻ ref-42 (ለድጋፍ ያጋሩ)')).toBeOnTheScreen();
  });
});
