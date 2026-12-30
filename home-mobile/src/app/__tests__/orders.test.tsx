// Orders, visits and payments with the app's real routes and the fake backend (src/test/
// fake-backend.ts with src/test/fake-orders.ts, in the contracts' shapes).
// Done when (P1.M4): "A customer follows a visit from booking to rating, and opens a receipt,
// against the mock server." Also: the check-in code goes only to the recipient and to no cache or
// log, an action with no clear answer never claims that nothing changed, the rating's
// Idempotency-Key is kept after a lost answer and renewed after a refusal, one confirmation runs
// at a time, and amounts are shown as the API sent them.
import { act, fireEvent, renderRouter, screen, waitFor } from 'expo-router/testing-library';
import { router } from 'expo-router';
import { AccessibilityInfo, AppState, type AppStateStatus } from 'react-native';

import type { NetworkStatus } from '@/network/network-status';
import { keptRatingSender } from '@/orders/rating';
import { FAKE_CODE, FakeBackend } from '@/test/fake-backend';
import { FAKE_CHECK_IN_CODE, FAKE_QR_VALUE, FakeOrders, PLAN_ID, RECEIPT_ID, VISIT_ID } from '@/test/fake-orders';
import { createTestServices, testCities, type TestServices } from '@/test/test-services';

let mockServices: TestServices;
let mockNetwork: NetworkStatus = 'online';
let backend: FakeBackend;
let orders: FakeOrders;

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => mockNetwork }));

/** The screen-capture blocks held now, by key, and the iOS app-switcher protection. */
const mockCapture = { blocked: new Set<string>(), switcherProtected: false };
jest.mock('expo-screen-capture', () => {
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  const { useEffect } = require('react') as typeof import('react');
  return {
    usePreventScreenCapture: (key = 'default') => {
      useEffect(() => {
        mockCapture.blocked.add(key);
        return () => {
          mockCapture.blocked.delete(key);
        };
      }, [key]);
    },
    enableAppSwitcherProtectionAsync: async () => {
      mockCapture.switcherProtected = true;
    },
    disableAppSwitcherProtectionAsync: async () => {
      mockCapture.switcherProtected = false;
    },
  };
});

const NOW = new Date('2027-01-11T04:40:00Z');
const VISIT_PATH = `/api/v1/visits/${VISIT_ID}`;

beforeAll(() => {
  /* eslint-disable @typescript-eslint/no-require-imports */
  require('../_layout');
  require('../sign-in/_layout');
  require('../sign-in/index');
  require('../sign-in/code');
  require('../(tabs)/_layout');
  require('../(tabs)/index');
  require('../(tabs)/bookings');
  require('../(tabs)/payments');
  require('../(tabs)/support');
  require('../(tabs)/profile');
  require('../(customer)/_layout');
  require('../(customer)/orders/[agreementId]');
  require('../(customer)/visits/[occurrenceId]/index');
  require('../(customer)/visits/[occurrenceId]/rate');
  require('../(customer)/invoices/[invoiceId]');
  require('../(customer)/receipts/[receiptId]');
  /* eslint-enable @typescript-eslint/no-require-imports */
}, 120_000);

let logged: unknown[][];
let announced: string[];
let appStateListeners: ((state: AppStateStatus) => void)[];

beforeEach(async () => {
  mockCapture.blocked.clear();
  mockCapture.switcherProtected = false;
  announced = [];
  jest.spyOn(AccessibilityInfo, 'announceForAccessibility').mockImplementation((message: string) => {
    announced.push(message);
  });
  appStateListeners = [];
  // The preset's AppState mock has no state of its own: the app starts in the foreground.
  mockAppState('active');
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, listener) => {
    appStateListeners.push(listener as (state: AppStateStatus) => void);
    return {
      remove: () => {
        appStateListeners = appStateListeners.filter((item) => item !== listener);
      },
    } as ReturnType<typeof AppState.addEventListener>;
  });
  backend = new FakeBackend(() => NOW);
  orders = new FakeOrders(() => NOW);
  backend.orders = orders;
  mockServices = createTestServices({ fetch: backend.fetch, now: () => NOW, isDevelopment: false });
  mockNetwork = 'online';
  await mockServices.preferenceStore.set('welcome-done', 'true');
  await mockServices.preferenceStore.set('city-id', testCities.items[0].id);
  await mockServices.preferenceStore.set('locale', 'en');
  logged = [];
  for (const method of ['log', 'info', 'warn', 'error', 'debug'] as const) {
    jest.spyOn(console, method).mockImplementation((...args: unknown[]) => {
      logged.push(args);
    });
  }
});

afterEach(() => jest.restoreAllMocks());

async function signIn() {
  await renderRouter('./src/app', { initialUrl: '/profile' });
  await fireEvent.press(await screen.findByTestId('profile-sign-in'));
  await fireEvent.changeText(await screen.findByTestId('phone-input'), '0900000012');
  await fireEvent.press(screen.getByTestId('send-code'));
  await fireEvent.changeText(await screen.findByTestId('otp-input'), FAKE_CODE);
  await fireEvent.press(screen.getByTestId('verify-code'));
  await screen.findByTestId('profile-phone');
}

function mockAppState(state: AppStateStatus) {
  (AppState as { currentState: AppStateStatus }).currentState = state;
}

/** The app moves to the background or back to the foreground. */
async function setAppState(state: AppStateStatus) {
  mockAppState(state);
  await act(async () => {
    for (const listener of [...appStateListeners]) {
      listener(state);
    }
  });
}

async function advanceTime(ms: number) {
  await act(async () => {
    jest.advanceTimersByTime(ms);
  });
}

/** Lets the answers in flight arrive (the timers are fake: no setImmediate). */
async function settle() {
  await act(async () => {
    for (let turn = 0; turn < 20; turn += 1) {
      await Promise.resolve();
    }
    jest.advanceTimersByTime(100);
  });
}

async function go(path: string) {
  await act(async () => {
    router.navigate(path as never);
  });
}

async function openVisit(period: 'upcoming' | 'past' = 'upcoming') {
  await go('/bookings');
  if (period === 'past') {
    await fireEvent.press(await screen.findByTestId('segment-past'));
  }
  await fireEvent.press(await screen.findByTestId(`visit-${VISIT_ID}`));
  await screen.findByTestId('visit-status');
}

/** Moves the visit on, then refreshes the open visit screen. */
async function advance(status: Parameters<FakeOrders['advance']>[0], label: string) {
  orders.advance(status);
  await fireEvent.press(screen.getByTestId('visit-refresh'));
  await waitFor(() => expect(screen.getByTestId('visit-status')).toHaveTextContent(label));
}

function requestsTo(method: string, path: string) {
  return backend.requests.filter((request) => request.method === method && request.path === path);
}

/** Every cache row, as the store keeps it, and every console call: neither may hold the code. */
function expectCodeNowhere() {
  const reversed = Array.from(FAKE_CHECK_IN_CODE).reverse().join('');
  const rows = JSON.stringify([...mockServices.store.rows.values()]);
  for (const secret of [FAKE_CHECK_IN_CODE, reversed, FAKE_QR_VALUE]) {
    expect(rows).not.toContain(secret);
    expect(JSON.stringify(logged)).not.toContain(secret);
  }
  // Nothing of the customer's records is kept on the phone: only reference data and the profile.
  const resources = new Set([...mockServices.store.rows.values()].map((row) => row.resource));
  for (const resource of resources) {
    expect(['market', 'cities', 'catalogueCategories', 'catalogueServices', 'paymentMethods', 'addressSchema', 'subCities', 'customerProfile', 'customerAddresses']).toContain(resource);
  }
}

describe('a visit from booking to rating, and its receipt', () => {
  it('follows the visit day, confirms, rates once after a lost answer, and opens the receipt', async () => {
    await signIn();
    await openVisit();

    // Booked: no provider yet, so no code.
    expect(screen.getByTestId('visit-status')).toHaveTextContent('Finding provider');
    expect(screen.getByText('Your check-in code shows here once a provider is confirmed.')).toBeOnTheScreen();
    expect(screen.getByText('Home cleaning · 4 hours')).toBeOnTheScreen();
    expect(screen.getByTestId('step-confirmed-current')).toBeOnTheScreen();
    expect(screen.queryByTestId('check-in-code')).toBeNull();

    // Provider confirmed: the provider's first name, and the code with its QR alternative.
    await advance('PROVIDER_CONFIRMED', 'Scheduled');
    expect(await screen.findByTestId('check-in-code')).toBeOnTheScreen();
    expect(screen.getByLabelText('Check-in code 4 8 1 5')).toBeOnTheScreen();
    expect(screen.getByText('Show this to Testa when they arrive. Never share it by phone or message.')).toBeOnTheScreen();
    expect(screen.getByLabelText('Testa, Lead')).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('check-in-toggle'));
    expect(screen.getByTestId('check-in-qr')).toBeOnTheScreen();
    expect(screen.getByTestId('step-confirmed-done')).toBeOnTheScreen();

    await advance('EN_ROUTE', 'On the way');
    expect(screen.getByTestId('step-onTheWay-done')).toBeOnTheScreen();

    // Checked in: the code is spent, and no longer shown.
    await advance('ARRIVED', 'Arrived');
    expect(screen.queryByTestId('check-in-code')).toBeNull();
    expect(screen.getByText('Checked in at 7:40 AM (1:40 local time)')).toBeOnTheScreen();
    await advance('IN_PROGRESS', 'In progress');

    // Completed: the provider's note, the confirmation, then the rating.
    await advance('COMPLETED', 'Completed');
    expect(await screen.findByText('Testa has finished')).toBeOnTheScreen();
    expect(await screen.findByTestId('completion-note')).toHaveTextContent('Kitchen and both bedrooms cleaned.');
    expect(screen.queryByTestId('visit-refresh')).toBeNull();
    await fireEvent.press(screen.getByTestId('confirm-completion'));
    expect(await screen.findByTestId('completion-confirmed')).toBeOnTheScreen();
    expect(orders.visit.completionConfirmedAt).toBeDefined();

    await fireEvent.press(screen.getByTestId('rate-visit'));
    expect(await screen.findByText('How was your visit with Testa?')).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('rate-overall-5'));
    await fireEvent.press(screen.getByTestId('rate-aspect-quality-4'));
    expect(screen.getByText('On time')).toBeOnTheScreen();
    await fireEvent.changeText(screen.getByTestId('rate-feedback'), 'Very careful with the plants.');

    // The answer is lost: the app sends the same rating again with the same key; it counts once.
    backend.loseNextAnswer('POST', `${VISIT_PATH}/rating`);
    await fireEvent.press(screen.getByTestId('rate-send'));
    expect(await screen.findByTestId('visit-rated', {}, { timeout: 15_000 })).toHaveTextContent('Thank you. You rated this visit.');
    const ratings = requestsTo('POST', `${VISIT_PATH}/rating`);
    expect(ratings).toHaveLength(2);
    expect(new Set(ratings.map((request) => request.headers['idempotency-key'])).size).toBe(1);
    expect(ratings[0].body).toEqual({ overall: 5, aspects: [{ code: 'quality', score: 4 }], feedback: 'Very careful with the plants.' });
    expect(orders.rating?.overall).toBe(5);

    // The receipt of the plan's invoice, from the Payments tab: a payment confirmation (no receipt
    // number configured yet), with the amount exactly as sent.
    await go('/payments');
    await fireEvent.press(await screen.findByTestId('segment-receipts'));
    await fireEvent.press(await screen.findByTestId(`receipt-${RECEIPT_ID}`));
    expect(await screen.findByTestId('receipt-title')).toHaveTextContent('Payment confirmation');
    expect(screen.getByTestId('receipt-amount')).toHaveTextContent('ETB 10,000.00');
    expect(await screen.findByText('Fake wallet')).toBeOnTheScreen();
    expect(screen.getByText('PY-TEST-0001')).toBeOnTheScreen();

    expectCodeNowhere();
  }, 60_000);

  it('shows the order with its price as sent, its upcoming visit and its invoice', async () => {
    await signIn();
    await go('/bookings');
    await fireEvent.press(await screen.findByTestId('segment-orders'));
    await fireEvent.press(await screen.findByTestId(`order-${PLAN_ID}`));
    expect(await screen.findByTestId('order-price')).toHaveTextContent('ETB 1,250.00');
    expect(screen.getByText('Price per visit')).toBeOnTheScreen();
    expect(screen.getByTestId('order-schedule')).toHaveTextContent('Mon, Thu · 8:00 AM (2:00 local time) · 4 hours');
    expect(await screen.findByText('Bole · 03')).toBeOnTheScreen();
    expect(await screen.findByTestId(`visit-${VISIT_ID}`)).toBeOnTheScreen();
    await fireEvent.press(await screen.findByTestId(`invoice-${'0195c0de-0000-7000-8000-0000000004a1'}`));
    expect(await screen.findByTestId('invoice-balance')).toHaveTextContent('ETB 0.00');
    expect(screen.getByText('8 × ETB 1,250.00')).toBeOnTheScreen();
    // The coordinates of the map pin are never shown.
    expect(screen.queryByText(/9\.0000,38\.7500/)).toBeNull();
  }, 60_000);
});

describe('the check-in code', () => {
  it('tells a gift payer that only the recipient gets it (403)', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    orders.codeForbidden = true;
    await signIn();
    await openVisit();
    expect(await screen.findByTestId('check-in-recipient-only')).toHaveTextContent('The check-in code goes only to the person receiving the service.');
    expect(screen.queryByTestId('check-in-code')).toBeNull();
  }, 60_000);

  it('says when code check-in is paused, and still shows the code', async () => {
    orders.advance('EN_ROUTE');
    orders.codeLockedUntil = '2027-01-11T05:10:00Z';
    await signIn();
    await openVisit();
    expect(await screen.findByTestId('check-in-locked')).toHaveTextContent(/until 8:10 AM \(2:10 local time\)/);
    expect(screen.getByTestId('check-in-code')).toBeOnTheScreen();
    expectCodeNowhere();
  }, 60_000);

  it('offers to load the code again when it could not be loaded', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    orders.failNext('GET', `${VISIT_PATH}/check-in-code`, 500);
    await signIn();
    await openVisit();
    await fireEvent.press(await screen.findByTestId('check-in-retry'));
    expect(await screen.findByTestId('check-in-code')).toBeOnTheScreen();
  }, 60_000);
});

describe('actions without a clear answer', () => {
  async function completedVisit() {
    orders.advance('COMPLETED');
    await signIn();
    await openVisit('past');
    await screen.findByTestId('confirm-completion');
  }

  it('a 5xx on the confirmation never says that nothing changed', async () => {
    await completedVisit();
    orders.failNext('POST', `${VISIT_PATH}/completion-confirmation`, 500);
    await fireEvent.press(screen.getByTestId('confirm-completion'));
    expect(await screen.findByText('We could not tell whether this went through. Check your connection, then try again: it will not be done twice.')).toBeOnTheScreen();
    expect(screen.queryByText(/nothing (was|has) changed|nothing was done/i)).toBeNull();
    expect(screen.getByText('Reference fake-correlation-id')).toBeOnTheScreen();
    // Confirming again is safe: the contract answers it with the visit unchanged.
    await fireEvent.press(screen.getByTestId('confirm-completion'));
    expect(await screen.findByTestId('completion-confirmed')).toBeOnTheScreen();
  }, 60_000);

  it('a second tap while the confirmation runs sends nothing', async () => {
    await completedVisit();
    const held = backend.holdNextAnswer('POST', `${VISIT_PATH}/completion-confirmation`);
    await fireEvent.press(screen.getByTestId('confirm-completion'));
    await held.handled;
    await fireEvent.press(screen.getByTestId('confirm-completion'));
    held.release();
    expect(await screen.findByTestId('completion-confirmed')).toBeOnTheScreen();
    expect(requestsTo('POST', `${VISIT_PATH}/completion-confirmation`)).toHaveLength(1);
  }, 60_000);

  it('keeps the rating key after a 5xx and renews it after a refusal', async () => {
    await completedVisit();
    await fireEvent.press(screen.getByTestId('rate-visit'));
    await fireEvent.press(await screen.findByTestId('rate-overall-4'));

    // A refusal (422): the next attempt is a new request, with a new key.
    orders.failNext('POST', `${VISIT_PATH}/rating`, 422);
    await fireEvent.press(screen.getByTestId('rate-send'));
    expect(await screen.findByText('Please check your answers and try again.')).toBeOnTheScreen();

    // No clear answer (500): kept, and the same rating is sent again with the same key.
    orders.failNext('POST', `${VISIT_PATH}/rating`, 500);
    await fireEvent.press(screen.getByTestId('rate-send'));
    expect(await screen.findByText('We could not tell whether this went through. Check your connection, then try again: it will not be done twice.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('rate-send'));
    expect(await screen.findByTestId('visit-rated', {}, { timeout: 10_000 })).toBeOnTheScreen();

    const keys = requestsTo('POST', `${VISIT_PATH}/rating`).map((request) => request.headers['idempotency-key']);
    expect(keys).toHaveLength(3);
    expect(keys[1]).not.toBe(keys[0]);
    expect(keys[2]).toBe(keys[1]);
  }, 60_000);

  it('asks for an overall score before sending, and counts the note in characters', async () => {
    await completedVisit();
    await fireEvent.press(screen.getByTestId('rate-visit'));
    await fireEvent.press(await screen.findByTestId('rate-send'));
    expect(await screen.findByTestId('rate-overall-required')).toBeOnTheScreen();
    expect(requestsTo('POST', `${VISIT_PATH}/rating`)).toHaveLength(0);

    // 1000 emoji are 1000 characters (2000 UTF-16 units): accepted; one more is too long.
    await fireEvent.changeText(screen.getByTestId('rate-feedback'), '😀'.repeat(1000));
    expect(screen.getByTestId('rate-feedback-count')).toHaveTextContent('1000 of 1000 characters');
    expect(screen.queryByText('Please keep your note to 1000 characters.')).toBeNull();
    await fireEvent.changeText(screen.getByTestId('rate-feedback'), '😀'.repeat(1001));
    expect(screen.getByText('Please keep your note to 1000 characters.')).toBeOnTheScreen();
  }, 60_000);
});

describe('signed out and sign-out', () => {
  it('drops what was shown when the customer signs out', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    await signIn();
    await openVisit();
    await screen.findByTestId('check-in-code');
    await go('/profile');
    await fireEvent.press(await screen.findByTestId('sign-out'));
    await waitFor(() => expect(screen.queryByTestId('profile-phone')).toBeNull(), { timeout: 10_000 });
    await go(`/visits/${VISIT_ID}`);
    await waitFor(() => expect(screen.queryByTestId('check-in-code')).toBeNull());
    expect(screen.queryByTestId('visit-status')).toBeNull();
    expectCodeNowhere();
  }, 60_000);
});

describe('the visit screen in the background (review of PR #85)', () => {
  const reads = () => requestsTo('GET', VISIT_PATH).length;
  const codeReads = () => requestsTo('GET', `${VISIT_PATH}/check-in-code`).length;

  it('reads the visit once on open, polls only in the foreground, and drops the code in the background', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    await signIn();
    await openVisit();
    expect(await screen.findByTestId('check-in-code')).toBeOnTheScreen();
    expect(reads()).toBe(1);
    expect(codeReads()).toBe(1);

    // In the foreground: one poll every 30 s, and the code is read again with it.
    await advanceTime(30_000);
    await waitFor(() => expect(reads()).toBe(2));
    await waitFor(() => expect(codeReads()).toBe(2));

    // In the background: the code leaves the tree at once, and nothing is read for 2 minutes.
    await setAppState('background');
    expect(screen.queryByTestId('check-in-code')).toBeNull();
    expect(screen.queryByText('Check-in code 4 8 1 5')).toBeNull();
    await advanceTime(120_000);
    expect(reads()).toBe(2);

    // Back in the foreground: one read at once, and the code again, read once.
    await setAppState('active');
    await waitFor(() => expect(reads()).toBe(3));
    expect(await screen.findByTestId('check-in-code')).toBeOnTheScreen();
    await settle();
    await advanceTime(1_000);
    expect(reads()).toBe(3);
    expect(codeReads()).toBe(3);

    // And the next poll reads the code again.
    await advanceTime(30_000);
    await waitFor(() => expect(codeReads()).toBe(4));
  }, 60_000);

  it('a visit under another screen is not read again on the return to the foreground', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    await signIn();
    await openVisit();
    await screen.findByTestId('check-in-code');
    await fireEvent.press(screen.getByTestId('visit-open-order'));
    await screen.findByTestId('order-price');
    await settle();
    const before = reads();
    const codeBefore = codeReads();
    await setAppState('background');
    await setAppState('active');
    await settle();
    await advanceTime(31_000);
    await settle();
    expect(reads()).toBe(before);
    expect(codeReads()).toBe(codeBefore);
  }, 60_000);

  it('never shows a code whose window has already ended', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    orders.codeValidUntil = '2027-01-11T04:39:59Z';
    await signIn();
    await openVisit();
    // The answers arrive, and no timer runs: the code is not shown even for a moment.
    await act(async () => {
      for (let turn = 0; turn < 50; turn += 1) {
        await Promise.resolve();
      }
    });
    expect(screen.queryByTestId('check-in-code')).toBeNull();
    expect(await screen.findByTestId('check-in-expired')).toBeOnTheScreen();
    expect(screen.queryByTestId('check-in-code')).toBeNull();
    expectCodeNowhere();
  }, 60_000);

  it('drops the code when its window ends while shown, and reads the visit again', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    orders.codeValidUntil = '2027-01-11T04:40:10Z';
    await signIn();
    await openVisit();
    await screen.findByTestId('check-in-code');
    const before = reads();
    // The visit read that follows is held: the code goes when the window ends, not with an answer.
    const held = backend.holdNextAnswer('GET', VISIT_PATH);
    await advanceTime(11_000);
    await held.handled;
    expect(screen.getByTestId('check-in-expired')).toBeOnTheScreen();
    expect(screen.queryByTestId('check-in-code')).toBeNull();
    expect(screen.queryByLabelText('Check-in code 4 8 1 5')).toBeNull();
    expect(reads()).toBe(before + 1);
    held.release();
    await settle();
  }, 60_000);
});

describe('screen capture while the check-in code shows', () => {
  it('is blocked while the visit can show its code and is in view, in the background too', async () => {
    await signIn();
    await openVisit();
    expect(mockCapture.blocked.size).toBe(0);

    await advance('PROVIDER_CONFIRMED', 'Scheduled');
    await screen.findByTestId('check-in-code');
    expect(mockCapture.blocked.size).toBe(1);
    await waitFor(() => expect(mockCapture.switcherProtected).toBe(true));

    // Leaving the foreground: the code's data goes at once, but the block and the iOS switcher
    // protection stay, for the snapshot the phone takes now.
    await setAppState('inactive');
    expect(screen.queryByTestId('check-in-code')).toBeNull();
    await settle();
    expect(mockCapture.blocked.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(true);
    await setAppState('background');
    await settle();
    expect(mockCapture.blocked.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(true);
    await setAppState('active');
    await screen.findByTestId('check-in-code');
    expect(mockCapture.blocked.size).toBe(1);

    // Checked in: the code is spent; the screen can be captured again.
    await advance('ARRIVED', 'Arrived');
    expect(mockCapture.blocked.size).toBe(0);
    await waitFor(() => expect(mockCapture.switcherProtected).toBe(false));
  }, 60_000);

  it('is not blocked on the screens pushed over the visit, and blocked again on the way back', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    await signIn();
    await openVisit();
    await screen.findByTestId('check-in-code');
    await waitFor(() => expect(mockCapture.switcherProtected).toBe(true));

    await fireEvent.press(screen.getByTestId('visit-open-order'));
    await screen.findByTestId('order-price');
    await settle();
    expect(mockCapture.blocked.size).toBe(0);
    expect(mockCapture.switcherProtected).toBe(false);

    const backs = screen.getAllByLabelText('Back');
    await fireEvent.press(backs[backs.length - 1]);
    await waitFor(() => expect(screen).toHavePathname(`/visits/${VISIT_ID}`));
    await settle();
    expect(mockCapture.blocked.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(true);
  }, 60_000);

  it('stays blocked with the same visit opened twice, when the second one closes', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    await signIn();
    await openVisit();
    await screen.findByTestId('check-in-code');
    await fireEvent.press(screen.getByTestId('visit-open-order'));
    await fireEvent.press(await screen.findByTestId(`visit-${VISIT_ID}`));
    // The code is held only on the screen in view: one card, the second visit's.
    await waitFor(() => expect(screen.getAllByTestId('check-in-code', { includeHiddenElements: true })).toHaveLength(1));
    await settle();
    expect(mockCapture.blocked.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(true);

    // Back to the order, then to the first visit: its code is still blocked.
    let backs = screen.getAllByLabelText('Back');
    await fireEvent.press(backs[backs.length - 1]);
    await settle();
    backs = screen.getAllByLabelText('Back');
    await fireEvent.press(backs[backs.length - 1]);
    await waitFor(() => expect(screen).toHavePathname(`/visits/${VISIT_ID}`));
    await settle();
    expect(screen.queryAllByTestId('check-in-code', { includeHiddenElements: true })).toHaveLength(1);
    expect(mockCapture.blocked.size).toBe(1);
    expect(mockCapture.switcherProtected).toBe(true);
  }, 60_000);
});

describe('late answers (review of PR #85)', () => {
  async function completedVisit() {
    orders.advance('COMPLETED');
    await signIn();
    await openVisit('past');
    await screen.findByTestId('confirm-completion');
  }

  it('a rating answered after the customer went back does not pop the visit screen', async () => {
    await completedVisit();
    await fireEvent.press(screen.getByTestId('rate-visit'));
    await fireEvent.press(await screen.findByTestId('rate-overall-5'));
    const held = backend.holdNextAnswer('POST', `${VISIT_PATH}/rating`);
    await fireEvent.press(screen.getByTestId('rate-send'));
    await held.handled;
    const backButtons = screen.getAllByLabelText('Back');
    await fireEvent.press(backButtons[backButtons.length - 1]);
    await waitFor(() => expect(screen).toHavePathname(`/visits/${VISIT_ID}`));
    held.release();
    await settle();
    await advanceTime(1_000);
    expect(screen).toHavePathname(`/visits/${VISIT_ID}`);
    expect(announced).not.toContain('Thank you. Your rating was sent.');
  }, 60_000);

  it('a rating answered after a sign-out is neither announced nor followed by a navigation', async () => {
    await completedVisit();
    await fireEvent.press(screen.getByTestId('rate-visit'));
    await fireEvent.press(await screen.findByTestId('rate-overall-5'));
    const held = backend.holdNextAnswer('POST', `${VISIT_PATH}/rating`);
    await fireEvent.press(screen.getByTestId('rate-send'));
    await held.handled;
    // The customer leaves for the Profile tab and signs out while the rating is on its way.
    await go('/profile');
    await fireEvent.press(await screen.findByTestId('sign-out'));
    await waitFor(() => expect(screen.queryByTestId('profile-phone')).toBeNull(), { timeout: 10_000 });
    held.release();
    await settle();
    await advanceTime(1_000);
    expect(announced).not.toContain('Thank you. Your rating was sent.');
    expect(screen).toHavePathname('/profile');
    expect(keptRatingSender()).toBeUndefined();
  }, 60_000);

  it('two taps on Confirm in the same frame send one request', async () => {
    await completedVisit();
    const button = screen.getByTestId('confirm-completion');
    // Both taps reach the handler before React renders again (one act scope): only a guard
    // that is set at once, not the disabled state, stops the second.
    await act(async () => {
      await Promise.all([fireEvent.press(button), fireEvent.press(button)]);
    });
    expect(await screen.findByTestId('completion-confirmed')).toBeOnTheScreen();
    expect(requestsTo('POST', `${VISIT_PATH}/completion-confirmation`)).toHaveLength(1);
  }, 60_000);

  it('a confirmation answered after the screen went is not announced', async () => {
    await completedVisit();
    const held = backend.holdNextAnswer('POST', `${VISIT_PATH}/completion-confirmation`);
    await fireEvent.press(screen.getByTestId('confirm-completion'));
    await held.handled;
    const backButtons = screen.getAllByLabelText('Back');
    await fireEvent.press(backButtons[backButtons.length - 1]);
    await waitFor(() => expect(screen.queryByTestId('confirm-completion')).toBeNull());
    held.release();
    await settle();
    expect(announced).not.toContain('You confirmed this visit.');
  }, 60_000);

  it('the cache clear signal blanks a record that is shown', async () => {
    orders.advance('PROVIDER_CONFIRMED');
    await signIn();
    await openVisit();
    await screen.findByTestId('check-in-code');
    await act(async () => {
      await mockServices.cache.clear();
    });
    expect(screen.queryByTestId('visit-status')).toBeNull();
    expect(screen.queryByTestId('check-in-code')).toBeNull();
  }, 60_000);
});

describe('receipts (review of PR #85)', () => {
  it('is a payment confirmation with a number but without the seller and tax lines', async () => {
    orders.receipt = { ...orders.receipt, number: 'RC-TEST-0001' };
    await signIn();
    await go(`/receipts/${RECEIPT_ID}`);
    expect(await screen.findByTestId('receipt-title')).toHaveTextContent('Payment confirmation');
    expect(screen.getByText('RC-TEST-0001')).toBeOnTheScreen();
  }, 60_000);

  it('is a receipt with its number, the seller and the tax lines', async () => {
    orders.receipt = {
      ...orders.receipt,
      number: 'RC-TEST-0001',
      seller: { legalName: 'Example Services PLC', taxRegistrationNumber: '0000000000' },
      taxLines: [{ taxCode: 'VAT', ratePercent: '15', taxableAmount: { amount: '8695.65', currency: 'ETB' }, amount: { amount: '1304.35', currency: 'ETB' } }],
    };
    await signIn();
    await go(`/receipts/${RECEIPT_ID}`);
    expect(await screen.findByTestId('receipt-title')).toHaveTextContent('Receipt RC-TEST-0001');
    expect(screen.getByText('VAT 15%')).toBeOnTheScreen();
  }, 60_000);

  it('says it cannot show a receipt whose seller is malformed', async () => {
    orders.receipt = { ...orders.receipt, seller: { legalName: 'Example Services PLC' } as never };
    await signIn();
    await go(`/receipts/${RECEIPT_ID}`);
    expect(await screen.findByTestId('retry')).toBeOnTheScreen();
    expect(screen.queryByTestId('receipt-title')).toBeNull();
  }, 60_000);
});
