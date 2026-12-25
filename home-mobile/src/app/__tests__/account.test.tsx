// The account screens with the app's real routes and the fake backend (src/test/fake-backend.ts).
// Done when (P1.M1): "A customer signs in, adds an address and signs out on a throttled network".
// Also: the email change with its step-up, the profile language after the first sign-in, and the
// details form of the market's address schema.
import { fireEvent, renderRouter, screen, waitFor } from 'expo-router/testing-library';

import type { NetworkStatus } from '@/network/network-status';
import { SESSION_KEY } from '@/session/session-store';
import { FAKE_CODE, FakeBackend, testSubCities } from '@/test/fake-backend';
import { createTestServices, testCities, type TestServices } from '@/test/test-services';

let mockServices: TestServices;
let mockNetwork: NetworkStatus = 'online';
let backend: FakeBackend;

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => mockNetwork }));

const NOW = new Date('2026-12-24T05:00:00Z');
const CITY_ID = testCities.items[0].id;
const SUB_CITY_ID = testSubCities.items[0].id;

beforeAll(() => {
  /* eslint-disable @typescript-eslint/no-require-imports */
  require('../_layout');
  require('../sign-in/_layout');
  require('../sign-in/index');
  require('../sign-in/code');
  require('../account/_layout');
  require('../account/details');
  require('../account/settings');
  require('../account/addresses');
  require('../account/address-pin');
  require('../account/address-form');
  require('../(tabs)/_layout');
  require('../(tabs)/index');
  require('../(tabs)/profile');
  /* eslint-enable @typescript-eslint/no-require-imports */
}, 120_000);

function setup(options: { timeoutMs?: number } = {}) {
  backend = new FakeBackend(() => NOW);
  mockServices = createTestServices({ fetch: backend.fetch, now: () => NOW, isDevelopment: false, timeoutMs: options.timeoutMs });
  mockNetwork = 'online';
}

async function returning() {
  await mockServices.preferenceStore.set('welcome-done', 'true');
  await mockServices.preferenceStore.set('city-id', CITY_ID);
  await mockServices.preferenceStore.set('locale', 'en');
}

async function signIn() {
  await renderRouter('./src/app', { initialUrl: '/profile' });
  await fireEvent.press(await screen.findByTestId('profile-sign-in'));
  await fireEvent.changeText(await screen.findByTestId('phone-input'), '0900000012');
  await fireEvent.press(screen.getByTestId('send-code'));
  await fireEvent.changeText(await screen.findByTestId('otp-input'), FAKE_CODE);
  await fireEvent.press(screen.getByTestId('verify-code'));
  await screen.findByTestId('profile-phone');
}

afterEach(() => jest.restoreAllMocks());

describe('on a throttled network', () => {
  // Every answer takes 300 ms, an attempt times out after 1.5 s, and answers get lost.
  it('a customer signs in, adds an address and signs out', async () => {
    setup({ timeoutMs: 1_500 });
    await returning();
    backend.latencyMs = 300;
    await renderRouter('./src/app', { initialUrl: '/profile' });
    await fireEvent.press(await screen.findByTestId('profile-sign-in', {}, { timeout: 5_000 }));

    // The code request's answer is lost: it is not sent again on its own (that would send a
    // second SMS); the customer is told, and tries again.
    backend.loseNextAnswer('POST', '/api/v1/auth/otp/challenges');
    await fireEvent.changeText(await screen.findByTestId('phone-input'), '0900000012');
    await fireEvent.press(screen.getByTestId('send-code'));
    expect(await screen.findByText('The connection is slow and the answer did not arrive. Please try again.', {}, { timeout: 5_000 })).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('send-code'));
    await fireEvent.changeText(await screen.findByTestId('otp-input', {}, { timeout: 5_000 }), FAKE_CODE);
    await fireEvent.press(screen.getByTestId('verify-code'));
    expect(await screen.findByTestId('profile-phone', {}, { timeout: 5_000 })).toBeOnTheScreen();
    expect(backend.requests.filter((request) => request.path === '/api/v1/auth/otp/challenges')).toHaveLength(2);

    // Add an address: the pin from the phone's position, then the details.
    await fireEvent.press(screen.getByTestId('profile-addresses'));
    expect(await screen.findByText('No saved addresses yet', {}, { timeout: 5_000 })).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('address-add'));
    mockServices.nextLocation = { status: 'located', coordinates: { latitude: 9.0101, longitude: 38.7613 } };
    await fireEvent.press(await screen.findByTestId('pin-use-location', {}, { timeout: 5_000 }));
    expect(await screen.findByText('Pin at 9.010100, 38.761300')).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('pin-confirm'));
    await fireEvent.changeText(await screen.findByTestId('form-label', {}, { timeout: 5_000 }), 'Home');
    await fireEvent.press(screen.getByTestId('form-sub_city'));
    await fireEvent.press(await screen.findByTestId(`form-sub_city-${SUB_CITY_ID}`, {}, { timeout: 5_000 }));
    await fireEvent.changeText(screen.getByTestId('form-woreda'), '03');
    await fireEvent.changeText(screen.getByTestId('form-landmark'), 'Example: behind the example building, blue gate');

    // The save's answer is lost too: sent again with the same Idempotency-Key, saved once.
    backend.loseNextAnswer('POST', '/api/v1/customer/addresses');
    await fireEvent.press(screen.getByTestId('address-save'));

    expect(await screen.findByText('Home', {}, { timeout: 10_000 })).toBeOnTheScreen();
    expect(screen).toHavePathname('/account/addresses');
    const creates = backend.requests.filter((request) => request.method === 'POST' && request.path === '/api/v1/customer/addresses');
    expect(creates).toHaveLength(2);
    expect(new Set(creates.map((request) => request.headers['idempotency-key'])).size).toBe(1);
    expect(backend.addresses).toHaveLength(1);
    expect(backend.addresses[0].values).toEqual({
      location: '9.010100,38.761300',
      city: CITY_ID,
      sub_city: SUB_CITY_ID,
      woreda: '03',
      landmark: 'Example: behind the example building, blue gate',
    });
    expect(screen.getByText('Bole · 03')).toBeOnTheScreen();

    // Sign out: the device is signed out and wiped at once, whatever the slow server does.
    await fireEvent.press(screen.getByLabelText('Back'));
    await fireEvent.press(await screen.findByTestId('sign-out', {}, { timeout: 5_000 }));
    expect(await screen.findByTestId('profile-sign-in', {}, { timeout: 5_000 })).toBeOnTheScreen();
    expect(mockServices.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect([...mockServices.store.rows.keys()].some((key) => key.includes('customer'))).toBe(false);
    await waitFor(() => expect(backend.sessionRevoked()).toBe(true), { timeout: 5_000 });
  }, 60_000);
});

// M1 of the PR #71 review: an Idempotency-Key belongs to one body (src/api/idempotency.ts).
describe('saving a new address: the Idempotency-Key', () => {
  async function fillNewAddress(woreda: string) {
    await fireEvent.press(screen.getByTestId('profile-addresses'));
    await fireEvent.press(await screen.findByTestId('address-add'));
    await fireEvent.changeText(await screen.findByTestId('pin-latitude'), '9.01');
    await fireEvent.changeText(screen.getByTestId('pin-longitude'), '38.76');
    await fireEvent.press(screen.getByTestId('pin-confirm'));
    await fireEvent.changeText(await screen.findByTestId('form-label'), 'Home');
    await fireEvent.press(screen.getByTestId('form-sub_city'));
    await fireEvent.press(await screen.findByTestId(`form-sub_city-${SUB_CITY_ID}`));
    await fireEvent.changeText(screen.getByTestId('form-woreda'), woreda);
    await fireEvent.changeText(screen.getByTestId('form-landmark'), 'Example gate');
  }
  const creates = () => backend.requests.filter((request) => request.method === 'POST' && request.path === '/api/v1/customer/addresses');
  const keys = () => creates().map((request) => request.headers['idempotency-key']);

  it('(a) after a 422 the customer edits and saves again: a new key, and it is saved', async () => {
    setup();
    await returning();
    await signIn();
    await fillNewAddress('three');

    await fireEvent.press(screen.getByTestId('address-save'));
    expect(await screen.findByText('This value is not accepted.')).toBeOnTheScreen();
    await fireEvent.changeText(screen.getByTestId('form-woreda'), '03');
    await fireEvent.press(screen.getByTestId('address-save'));

    expect(await screen.findByText('Home')).toBeOnTheScreen();
    expect(screen).toHavePathname('/account/addresses');
    expect(keys()).toHaveLength(2);
    expect(keys()[1]).not.toBe(keys()[0]);
    expect(backend.addresses).toHaveLength(1);
  });

  it('(a2) after a 422 for too many addresses, the same values saved again get a new key, not the kept 422', async () => {
    setup();
    await returning();
    await signIn();
    backend.addressLimit = 0;
    await fillNewAddress('03');

    await fireEvent.press(screen.getByTestId('address-save'));
    expect(await screen.findByText('You have saved as many addresses as you can. Delete one first.')).toBeOnTheScreen();
    backend.addressLimit = 1; // as if the customer deleted one on another device
    await fireEvent.press(screen.getByTestId('address-save'));

    expect(await screen.findByText('Home')).toBeOnTheScreen();
    expect(keys()).toHaveLength(2);
    expect(keys()[1]).not.toBe(keys()[0]);
    expect(backend.addresses).toHaveLength(1);
  });

  it('(b) after the answers were lost, saving the same values again reuses the key: saved once', async () => {
    setup({ timeoutMs: 300 });
    await returning();
    await signIn();
    await fillNewAddress('03');
    for (let attempt = 0; attempt < 3; attempt++) {
      backend.loseNextAnswer('POST', '/api/v1/customer/addresses'); // saved, but the app never hears
    }

    await fireEvent.press(screen.getByTestId('address-save'));
    expect(await screen.findByTestId('address-message', {}, { timeout: 5_000 })).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('address-save'));

    expect(await screen.findByText('Home', {}, { timeout: 5_000 })).toBeOnTheScreen();
    expect(keys()).toHaveLength(4);
    expect(new Set(keys()).size).toBe(1);
    expect(backend.addresses).toHaveLength(1);
  });

  it('(c) after a failed connection the customer edits: the changed values get a new key', async () => {
    setup({ timeoutMs: 300 });
    await returning();
    await signIn();
    await fillNewAddress('03');
    for (let attempt = 0; attempt < 3; attempt++) {
      backend.failNextRequest('POST', '/api/v1/customer/addresses');
    }

    await fireEvent.press(screen.getByTestId('address-save'));
    expect(await screen.findByText('You are offline. Connect to the internet to save this.', {}, { timeout: 5_000 })).toBeOnTheScreen();
    await fireEvent.changeText(screen.getByTestId('form-landmark'), 'Example gate, blue door');
    await fireEvent.press(screen.getByTestId('address-save'));

    expect(await screen.findByText('Home', {}, { timeout: 5_000 })).toBeOnTheScreen();
    expect(keys()).toHaveLength(4);
    expect(new Set(keys().slice(0, 3)).size).toBe(1);
    expect(keys()[3]).not.toBe(keys()[0]);
    expect(backend.addresses).toHaveLength(1);
    expect(backend.addresses[0].values.landmark).toBe('Example gate, blue door');
  });
});

describe('personal details', () => {
  it('changing the email asks for a step-up code, then saves the same change', async () => {
    setup();
    await returning();
    await signIn();
    await fireEvent.press(screen.getByTestId('profile-details'));

    await fireEvent.changeText(await screen.findByTestId('details-email'), 'example@example.test');
    await fireEvent.press(screen.getByTestId('details-save'));

    expect(await screen.findByTestId('step-up')).toBeOnTheScreen();
    expect(backend.profile?.email).toBeUndefined();
    await fireEvent.press(screen.getByTestId('step-up-send'));
    await fireEvent.changeText(await screen.findByTestId('step-up-otp'), FAKE_CODE);
    await fireEvent.press(screen.getByTestId('step-up-verify'));

    expect(await screen.findByText('Your details are saved.')).toBeOnTheScreen();
    expect(backend.profile?.email).toBe('example@example.test');
    const patches = backend.requests.filter((request) => request.method === 'PATCH' && request.path === '/api/v1/customer/profile' && 'email' in (request.body as object));
    expect(patches).toHaveLength(2);
    // The retry went with the step-up's access token, which replaced the one in memory.
    expect(patches[1].headers.authorization).not.toBe(patches[0].headers.authorization);
  });

  it('a name change needs no step-up', async () => {
    setup();
    await returning();
    await signIn();
    await fireEvent.press(screen.getByTestId('profile-details'));

    await fireEvent.changeText(await screen.findByTestId('details-first-name'), 'Example');
    await fireEvent.press(screen.getByTestId('details-save'));

    expect(await screen.findByText('Your details are saved.')).toBeOnTheScreen();
    expect(screen.queryByTestId('step-up')).toBeNull();
    expect(backend.profile?.firstName).toBe('Example');
  });
});

describe('the profile language', () => {
  it('a first sign-in saves the language chosen on the phone as the profile language', async () => {
    setup();
    await returning();
    await signIn();

    await waitFor(() => expect(backend.profile?.language).toBe('en'));
    const patch = backend.requests.find((request) => request.method === 'PATCH' && request.path === '/api/v1/customer/profile');
    expect(patch?.body).toEqual({ lockVersion: 0, language: 'en' });
  });

  it('an existing profile brings its language to the app', async () => {
    setup();
    await returning();
    backend.profile = {
      id: '0195c0de-0000-7000-8000-0000000000c1',
      marketCode: 'ET',
      phoneNumber: '+251900000012',
      emailVerified: false,
      language: 'am',
      calendarDisplay: 'ETHIOPIAN',
      showLocalTime: true,
      createdAt: '2026-12-01T05:00:00Z',
      updatedAt: '2026-12-01T05:00:00Z',
      lockVersion: 3,
    };
    await signIn();

    await waitFor(() => expect(mockServices.preferenceStore.values.get('locale')).toBe('am'));
    expect(backend.requests.some((request) => request.method === 'PATCH')).toBe(false);
  });
});

describe('the address form', () => {
  it('asks for every required field of the market schema before sending', async () => {
    setup();
    await returning();
    await signIn();
    await fireEvent.press(screen.getByTestId('profile-addresses'));
    await fireEvent.press(await screen.findByTestId('address-add'));
    await fireEvent.changeText(await screen.findByTestId('pin-latitude'), '9.01');
    await fireEvent.changeText(screen.getByTestId('pin-longitude'), '38.76');
    await fireEvent.press(screen.getByTestId('pin-confirm'));

    await fireEvent.press(await screen.findByTestId('address-save'));

    expect(await screen.findByText('Check the highlighted fields.')).toBeOnTheScreen();
    expect(screen.getAllByText('This is required.').length).toBe(4); // label, sub-city, woreda, landmark
    expect(screen.getByText('No postcode needed.')).toBeOnTheScreen();
    expect(backend.requests.some((request) => request.method === 'POST' && request.path === '/api/v1/customer/addresses')).toBe(false);
  });

  it('a pin out of range is refused on the pin screen', async () => {
    setup();
    await returning();
    await signIn();
    await fireEvent.press(screen.getByTestId('profile-addresses'));
    await fireEvent.press(await screen.findByTestId('address-add'));

    await fireEvent.changeText(await screen.findByTestId('pin-latitude'), '91');
    await fireEvent.changeText(screen.getByTestId('pin-longitude'), '38.76');
    await fireEvent.press(screen.getByTestId('pin-confirm'));

    expect((await screen.findAllByText('Enter a latitude from -90 to 90 and a longitude from -180 to 180.')).length).toBeGreaterThan(0);
    expect(screen).toHavePathname('/account/address-pin');
  });

  it('"Use my location" refused: says to enter the coordinates', async () => {
    setup();
    await returning();
    await signIn();
    await fireEvent.press(screen.getByTestId('profile-addresses'));
    await fireEvent.press(await screen.findByTestId('address-add'));
    mockServices.nextLocation = { status: 'denied' };

    await fireEvent.press(await screen.findByTestId('pin-use-location'));

    expect(await screen.findByTestId('pin-notice')).toHaveTextContent(/Enter the coordinates instead/);
  });
});
