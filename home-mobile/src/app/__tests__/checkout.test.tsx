// The in-app checkout with the app's real routes and the fake backend (src/test/fake-backend.ts
// with src/test/fake-payments.ts, in billing.yaml's shapes and RETRY rules).
// Done when (P1.M3): "Every payment state from Design §10.5 has a screen; a retry after a failed
// attempt never starts a second charge without the customer's acknowledgement." Also: an
// uncertain Idempotency-Key is kept until an answer settles it, a changed amount reloads the
// checkout, a countdown that runs out never says failed, the attempt is read only while its
// screen is in view and the app in the foreground (one read per return), the gateway's page opens
// only over https and its return is recorded once, and no phone number or gateway URL reaches a
// log or the cache.
import { act, fireEvent, renderRouter, screen, waitFor } from 'expo-router/testing-library';
import { router } from 'expo-router';
import { AccessibilityInfo, AppState, type AppStateStatus } from 'react-native';

import type { BrowserOutcome, PaymentBrowser } from '@/payments/browser';
import { FAKE_CODE, FakeBackend } from '@/test/fake-backend';
import { FakeOrders, INVOICE_ID } from '@/test/fake-orders';
import { FAKE_CHECKOUT_URL, FAKE_WALLET_E164, FAKE_WALLET_INPUT, FakePayments } from '@/test/fake-payments';
import { createTestServices, testCities, type TestServices } from '@/test/test-services';

let mockServices: TestServices;
let backend: FakeBackend;
let orders: FakeOrders;
let payments: FakePayments;
let clock: Date;

jest.mock('@/services/device-services', () => ({ createDeviceServices: () => mockServices }));
jest.mock('@/network/network-status', () => ({ useNetworkStatus: () => 'online' }));

const START = `/api/v1/invoices/${INVOICE_ID}/payment-attempts`;
const CHECKOUT = `/api/v1/invoices/${INVOICE_ID}/checkout`;
const RETRY_AFTER_LONG = { 'Retry-After': '120' };
const ATTEMPT_PATH = (id: string) => `/api/v1/payment-attempts/${id}`;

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
  require('../(customer)/invoices/[invoiceId]');
  require('../(customer)/checkout/[invoiceId]');
  /* eslint-enable @typescript-eslint/no-require-imports */
}, 120_000);

let logged: unknown[][];
let announced: string[];
let appStateListeners: ((state: AppStateStatus) => void)[];

beforeEach(async () => {
  announced = [];
  jest.spyOn(AccessibilityInfo, 'announceForAccessibility').mockImplementation((message: string) => {
    announced.push(message);
  });
  appStateListeners = [];
  mockAppState('active');
  jest.spyOn(AppState, 'addEventListener').mockImplementation((_type, listener) => {
    appStateListeners.push(listener as (state: AppStateStatus) => void);
    return {
      remove: () => {
        appStateListeners = appStateListeners.filter((item) => item !== listener);
      },
    } as ReturnType<typeof AppState.addEventListener>;
  });
  clock = new Date('2027-01-11T04:40:00Z');
  backend = new FakeBackend(() => clock);
  orders = new FakeOrders(() => clock);
  orders.invoice = { ...orders.invoice, status: 'DUE', paid: { amount: '0.00', currency: 'ETB' }, balance: { amount: '8370.00', currency: 'ETB' }, receipts: [] };
  payments = new FakePayments(() => clock);
  backend.orders = orders;
  backend.payments = payments;
  mockServices = createTestServices({ fetch: backend.fetch, now: () => clock, isDevelopment: false, timeoutMs: 2_000 });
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

function mockAppState(state: AppStateStatus) {
  (AppState as { currentState: AppStateStatus }).currentState = state;
}

async function setAppState(state: AppStateStatus) {
  mockAppState(state);
  await act(async () => {
    for (const listener of [...appStateListeners]) {
      listener(state);
    }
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

async function advanceTime(ms: number) {
  await act(async () => {
    jest.advanceTimersByTime(ms);
  });
  await settle();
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

/** From the invoice screen's "Pay" to the checkout. */
async function openCheckout(expect: 'checkout-form' | 'attempt-approve' | 'attempt-redirect' | 'checkout-paid' | 'checkout-not-payable' = 'checkout-form') {
  await signIn();
  await act(async () => {
    router.navigate(`/invoices/${INVOICE_ID}` as never);
  });
  await fireEvent.press(await screen.findByTestId('invoice-pay'));
  await screen.findByTestId(expect);
}

async function choose(method: 'fake-wallet' | 'fake-card', phone?: string) {
  await fireEvent.press(await screen.findByTestId(`method-${method}`));
  if (phone !== undefined) {
    await fireEvent.changeText(await screen.findByTestId('pay-phone'), phone);
  }
}

function requestsTo(method: string, path: string) {
  return backend.requests.filter((request) => request.method === method && request.path === path);
}

const starts = () => requestsTo('POST', START);
const keysSent = () => starts().map((request) => request.headers['idempotency-key']);
const reads = (attemptId: string) => requestsTo('GET', `/api/v1/payment-attempts/${attemptId}`).length;
const returns = (attemptId: string) => requestsTo('POST', `/api/v1/payment-attempts/${attemptId}/return`).length;

/** No phone number or gateway URL in a log, and nothing of the payment in the cache. */
function expectNothingKept() {
  const rows = JSON.stringify([...mockServices.store.rows.values()]);
  const logs = JSON.stringify(logged);
  for (const secret of [FAKE_WALLET_E164, FAKE_WALLET_INPUT, '911000077', FAKE_CHECKOUT_URL, 'fake-session-0123456789']) {
    expect(logs).not.toContain(secret);
    expect(rows).not.toContain(secret);
  }
  const resources = new Set([...mockServices.store.rows.values()].map((row) => row.resource));
  for (const resource of resources) {
    expect(['market', 'cities', 'catalogueCategories', 'catalogueServices', 'paymentMethods', 'addressSchema', 'subCities', 'customerProfile', 'customerAddresses']).toContain(resource);
  }
}

/**
 * An in-app browser whose page stays open until the test closes it: on iOS `browser.open`
 * resolves only when the customer closes the page.
 */
function heldBrowser() {
  const opened: string[] = [];
  let close: ((outcome: BrowserOutcome) => void) | undefined;
  const browser: PaymentBrowser = {
    open: (url) => {
      opened.push(url);
      return new Promise<BrowserOutcome>((resolve) => {
        close = resolve;
      });
    },
  };
  (mockServices as { browser: PaymentBrowser }).browser = browser;
  return {
    opened,
    close: async (outcome: BrowserOutcome) => {
      await act(async () => {
        close?.(outcome);
      });
      await settle();
    },
  };
}

describe('paying an invoice with mobile money', () => {
  it('starts one payment, counts down, reads the attempt while waiting and shows the payment received', async () => {
    await openCheckout();
    expect(screen.getByTestId('checkout-amount')).toHaveTextContent('ETB 8,370.00');
    // Grouped in the design's order, with the logo slot's initials.
    expect(screen.getByText('Mobile money')).toBeOnTheScreen();
    expect(screen.getByText('Cards')).toBeOnTheScreen();
    expect(screen.getByText('FW')).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('method-fake-wallet'));
    // The customer's own number is suggested; they type the wallet's.
    expect(await screen.findByTestId('pay-phone')).toHaveDisplayValue('900000012');
    await fireEvent.changeText(screen.getByTestId('pay-phone'), FAKE_WALLET_INPUT);

    // One request, however often it is pressed while it runs.
    const held = backend.holdNextAnswer('POST', START);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await held.handled;
    await fireEvent.press(screen.getByTestId('pay-submit'));
    held.release();
    expect(await screen.findByTestId('attempt-approve')).toBeOnTheScreen();
    expect(starts()).toHaveLength(1);
    expect(starts()[0].body).toEqual({ method: 'fake-wallet', expectedAmount: { amount: '8370.00', currency: 'ETB' }, phoneNumber: FAKE_WALLET_E164, acknowledgeEarlierAttemptAwaiting: false });
    expect(keysSent()[0]).toMatch(/^[0-9a-f-]{36}$/);

    expect(screen.getByTestId('attempt-title')).toHaveTextContent('Check your phone and approve the payment');
    expect(screen.getByText('ETB 8,370.00 · Fake wallet · number ending in 77')).toBeOnTheScreen();
    const timer = screen.getByTestId('approve-countdown');
    expect(timer).toHaveTextContent('5:00');
    expect(timer.props.accessibilityRole).toBe('timer');
    expect(timer.props.accessibilityLabel).toBe('Time left to approve: 5 minutes 0 seconds');
    expect(screen.getByTestId('attempt-status')).toHaveAccessibleName('Awaiting approval');
    expect(screen.getByTestId('attempt-text').props.accessibilityLiveRegion).toBe('polite');

    const attemptId = payments.attempts[0].id;
    // pollAfterSeconds is 5: a read every 5 s while waiting.
    clock = new Date(clock.getTime() + 5_000);
    await advanceTime(5_000);
    expect(reads(attemptId)).toBe(1);
    expect(screen.getByTestId('approve-countdown')).toHaveTextContent('4:55');

    payments.settle('SUCCEEDED');
    await advanceTime(5_000);
    expect(await screen.findByTestId('attempt-paid')).toBeOnTheScreen();
    expect(screen.getByTestId('attempt-title')).toHaveTextContent('Payment received');
    expect(screen.getByTestId('attempt-status')).toHaveAccessibleName('Paid');
    expect(announced).toContain('Payment received');
    // Final: no more reads.
    const after = reads(attemptId);
    await advanceTime(60_000);
    expect(reads(attemptId)).toBe(after);
    expect(payments.attempts).toHaveLength(1);
    expectNothingKept();

    await fireEvent.press(screen.getByTestId('attempt-see-invoice'));
    await waitFor(() => expect(screen).toHavePathname(`/invoices/${INVOICE_ID}`));
  }, 90_000);

  it('asks for the phone number before sending anything', async () => {
    await openCheckout();
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('method-error')).toHaveTextContent('Choose how to pay.');
    await choose('fake-wallet', '');
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByText('Enter the phone number to send the payment request to.')).toBeOnTheScreen();
    expect(starts()).toHaveLength(0);
  }, 60_000);
});

describe('a retry never starts a second charge without the customer\'s acknowledgement', () => {
  function seedAwaiting() {
    return payments.seedAttempt({
      method: 'fake-wallet',
      phoneNumberMasked: '+251*******77',
      customerActionExpiresAt: new Date(clock.getTime() + 240_000).toISOString(),
    });
  }

  it('"I didn\'t get the prompt": warns, waits for the customer, then resends the same request with the same key and the flag', async () => {
    seedAwaiting();
    await openCheckout('attempt-approve');
    await fireEvent.press(screen.getByTestId('attempt-no-prompt'));
    expect(await screen.findByTestId('prompt-sheet')).toBeOnTheScreen();
    // Not the design's "we cancel the first request": the contract cannot cancel it.
    expect(screen.getByText("If the first prompt still arrives, don't approve both: you would pay twice.")).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('sheet-resend'));

    // The form, with the same method chosen, saying a payment is under way.
    expect(await screen.findByTestId('checkout-form')).toBeOnTheScreen();
    expect(screen.getByTestId('checkout-pending-notice')).toBeOnTheScreen();
    expect(screen.getByTestId('method-fake-wallet')).toBeChecked();
    await fireEvent.changeText(screen.getByTestId('pay-phone'), FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));

    expect(await screen.findByTestId('earlier-warning')).toBeOnTheScreen();
    expect(screen.getByText('An earlier payment request is still waiting')).toBeOnTheScreen();
    expect(screen.getByText('Fake wallet from your account')).toBeOnTheScreen();
    expect(screen.getByText('If you approve both, you pay twice. Send a new request only if you will not approve the earlier one.')).toBeOnTheScreen();
    expect(starts()).toHaveLength(1);
    expect(starts()[0].body).toMatchObject({ acknowledgeEarlierAttemptAwaiting: false });
    expect(payments.attempts).toHaveLength(1);

    // Nothing is resent by itself, however long the customer reads.
    await advanceTime(120_000);
    expect(starts()).toHaveLength(1);
    expect(payments.attempts).toHaveLength(1);

    await fireEvent.press(screen.getByTestId('earlier-send-anyway'));
    expect(await screen.findByTestId('attempt-approve')).toBeOnTheScreen();
    expect(starts()).toHaveLength(2);
    const [first, second] = starts();
    expect(second.headers['idempotency-key']).toBe(first.headers['idempotency-key']);
    expect(second.body).toEqual({ ...(first.body as object), acknowledgeEarlierAttemptAwaiting: true });
    expect(payments.attempts).toHaveLength(2);
    expectNothingKept();
  }, 90_000);

  it('"Go back" sends nothing, shows the earlier payment again, and a later request gets a new key', async () => {
    seedAwaiting();
    await openCheckout('attempt-approve');
    await fireEvent.press(screen.getByTestId('attempt-change-method'));
    await choose('fake-card');
    await fireEvent.press(await screen.findByTestId('pay-submit'));
    await fireEvent.press(await screen.findByTestId('earlier-go-back'));
    expect(await screen.findByTestId('attempt-approve')).toBeOnTheScreen();
    expect(starts()).toHaveLength(1);

    await fireEvent.press(screen.getByTestId('attempt-change-method'));
    await choose('fake-card');
    await fireEvent.press(await screen.findByTestId('pay-submit'));
    await screen.findByTestId('earlier-warning');
    expect(starts()).toHaveLength(2);
    expect(keysSent()[1]).not.toBe(keysSent()[0]);
    expect(starts()[1].body).toMatchObject({ acknowledgeEarlierAttemptAwaiting: false });
    expect(payments.attempts).toHaveLength(1);
  }, 90_000);

  it('after a failed attempt, "Try again" chooses the same method and the new request still waits for nothing it does not need', async () => {
    await openCheckout();
    await choose('fake-wallet', FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-approve');
    payments.settle('FAILED', 'INSUFFICIENT_FUNDS');
    await advanceTime(5_000);
    expect(await screen.findByTestId('attempt-failed')).toBeOnTheScreen();
    expect(screen.getByTestId('attempt-title')).toHaveTextContent("The payment didn't go through");
    expect(screen.getByTestId('attempt-body')).toHaveTextContent("There wasn't enough money in the account.");
    expect(screen.getByTestId('attempt-status')).toHaveAccessibleName('Failed');
    // OPEN-QUESTION (refund timing): no promise of when money comes back.
    expect(screen.getByTestId('attempt-charged')).toHaveTextContent('If money left your account, contact us and we will check it.', { exact: false });

    await fireEvent.press(screen.getByTestId('attempt-try-again'));
    expect(await screen.findByTestId('checkout-form')).toBeOnTheScreen();
    expect(screen.getByTestId('method-fake-wallet')).toBeChecked();
    expect(screen.getByTestId('checkout-last-attempt')).toHaveTextContent("Your last payment with Fake wallet didn't go through. There wasn't enough money in the account.");
    await fireEvent.changeText(screen.getByTestId('pay-phone'), FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    // The failed attempt awaits nothing: a new attempt starts, with a new key.
    expect(await screen.findByTestId('attempt-approve')).toBeOnTheScreen();
    expect(keysSent()).toHaveLength(2);
    expect(keysSent()[1]).not.toBe(keysSent()[0]);
    expect(payments.attempts).toHaveLength(2);
  }, 90_000);
});

describe('the Idempotency-Key of a start whose outcome is unknown', () => {
  it('after lost answers, resends the same request with the same key: the server answers with the one attempt', async () => {
    await openCheckout();
    await choose('fake-wallet', FAKE_WALLET_INPUT);
    // The server handles the start, and every answer is lost (the client tries three times).
    backend.loseNextAnswer('POST', START);
    backend.loseNextAnswer('POST', START);
    backend.loseNextAnswer('POST', START);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    for (let attempt = 0; attempt < 3; attempt += 1) {
      await advanceTime(2_100);
    }
    expect(await screen.findByTestId('pay-locked')).toBeOnTheScreen();
    expect(screen.getByTestId('pay-error')).toHaveTextContent("We couldn't confirm whether your payment request went through.", { exact: false });
    expect(screen.queryByText(/couldn't start/)).toBeNull();
    expect(screen.getByTestId('locked-summary')).toHaveTextContent('ETB 8,370.00 with Fake wallet to the number ending in 0077');
    expect(screen.queryByTestId('locked-start-again')).toBeNull();
    expect(payments.attempts).toHaveLength(1);

    await fireEvent.press(screen.getByTestId('locked-retry'));
    expect(await screen.findByTestId('attempt-approve')).toBeOnTheScreen();
    expect(new Set(keysSent()).size).toBe(1);
    expect(starts()).toHaveLength(4);
    expect(payments.attempts).toHaveLength(1);
  }, 90_000);

  it('keeps an uncertain key through a 429, a 409 concurrent change, a 403 and a refused connection; a 422 settles it', async () => {
    await openCheckout();
    await choose('fake-card');
    payments.failNext('POST', START, 500);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('pay-locked')).toBeOnTheScreen();

    payments.failNext('POST', START, 429, undefined, RETRY_AFTER_LONG);
    await fireEvent.press(screen.getByTestId('locked-retry'));
    await waitFor(() => expect(screen.getByTestId('pay-error')).toHaveTextContent('You tried many times in a short time. Try again in 2 minutes.', { exact: false }));
    expect(screen.getByTestId('pay-locked')).toBeOnTheScreen();

    payments.failNext('POST', START, 409, 'urn:home-service:problem:concurrent-change');
    await fireEvent.press(screen.getByTestId('locked-retry'));
    await waitFor(() => expect(screen.getByTestId('pay-error')).toHaveTextContent("We couldn't confirm whether your payment request went through.", { exact: false }));

    payments.failNext('POST', START, 403);
    await fireEvent.press(screen.getByTestId('locked-retry'));
    await settle();
    expect(screen.getByTestId('pay-error')).toHaveTextContent("We couldn't confirm whether your payment request went through.", { exact: false });

    backend.failNextRequest('POST', START);
    backend.failNextRequest('POST', START);
    backend.failNextRequest('POST', START);
    await fireEvent.press(screen.getByTestId('locked-retry'));
    await settle();
    expect(screen.getByTestId('pay-locked')).toBeOnTheScreen();
    expect(screen.queryByText(/couldn't start/)).toBeNull();
    expect(screen.queryByTestId('locked-start-again')).toBeNull();
    const uncertainKey = keysSent()[0];
    expect(keysSent().every((key) => key === uncertainKey)).toBe(true);

    // A 422 is a final answer for the key: the form again, and the next request a new key.
    payments.failNext('POST', START, 422);
    await fireEvent.press(screen.getByTestId('locked-retry'));
    expect(await screen.findByTestId('pay-submit')).toBeOnTheScreen();
    expect(screen.queryByTestId('pay-locked')).toBeNull();
    expect(screen.getByTestId('pay-error')).toHaveTextContent('Check your choice and try again.', { exact: false });
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('attempt-redirect')).toBeOnTheScreen();
    expect(keysSent()[keysSent().length - 1]).not.toBe(uncertainKey);
  }, 90_000);

  it('after 503 gateway unavailable, resends the same key when the customer asks, with the wait it was given', async () => {
    await openCheckout();
    await choose('fake-card');
    payments.failNext('POST', START, 503, 'urn:home-service:problem:payment-gateway-unavailable', { 'Retry-After': '30' });
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('pay-locked')).toBeOnTheScreen();
    expect(screen.getByTestId('pay-error')).toHaveTextContent('press Try again in 30 seconds', { exact: false });
    expect(screen.getByTestId('pay-error')).toHaveTextContent('Reference: fake-payment-correlation', { exact: false });
    await fireEvent.press(screen.getByTestId('locked-retry'));
    expect(await screen.findByTestId('attempt-redirect')).toBeOnTheScreen();
    expect(keysSent()).toHaveLength(2);
    expect(keysSent()[1]).toBe(keysSent()[0]);
  }, 90_000);
});

describe('what the checkout shows', () => {
  it('reads the checkout again when the amount changed, and pays the new amount with a new key', async () => {
    await openCheckout();
    await choose('fake-card');
    payments.amountToPay = { amount: '9000.00', currency: 'ETB' };
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('checkout-notice')).toHaveTextContent('The amount to pay changed since you opened the checkout. Check the new amount before you pay.', { exact: false });
    await waitFor(() => expect(screen.getByTestId('checkout-amount')).toHaveTextContent('ETB 9,000.00'));
    expect(requestsTo('GET', CHECKOUT)).toHaveLength(2);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('attempt-redirect')).toBeOnTheScreen();
    expect(starts()[1].body).toMatchObject({ expectedAmount: { amount: '9000.00', currency: 'ETB' } });
    expect(keysSent()[1]).not.toBe(keysSent()[0]);
  }, 90_000);

  it('reads the checkout again when another payment is being processed, and shows that payment with the reason', async () => {
    await openCheckout();
    await choose('fake-card');
    // Meanwhile a payment for the invoice, from another device, is being processed.
    payments.seedAttempt({ method: 'fake-wallet', status: 'PROCESSING' });
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('checkout-notice')).toHaveTextContent('A payment for this invoice is already being processed. Wait for it to finish before you pay again.', { exact: false });
    expect(await screen.findByTestId('attempt-confirming')).toBeOnTheScreen();
    expect(announced).toContain('A payment for this invoice is already being processed. Wait for it to finish before you pay again.');
    expect(requestsTo('GET', CHECKOUT)).toHaveLength(2);
    expect(screen.queryByTestId('pay-locked')).toBeNull();
    expect(screen.queryByTestId('pay-submit')).toBeNull();
    expect(starts()).toHaveLength(1);
    expect(payments.attempts).toHaveLength(1);
  }, 90_000);

  it('says the payment is taking longer when the countdown runs out, never that it failed', async () => {
    await openCheckout();
    await choose('fake-wallet', FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-approve');
    clock = new Date(clock.getTime() + 301_000);
    await advanceTime(1_000);
    expect(await screen.findByTestId('attempt-takingLonger')).toBeOnTheScreen();
    expect(screen.getByTestId('attempt-title')).toHaveTextContent('This is taking longer than usual');
    expect(screen.getByTestId('attempt-body')).toHaveTextContent('Your payment has not failed.', { exact: false });
    expect(screen.getByTestId('attempt-status')).toHaveAccessibleName('Pending');
    expect(screen.queryByText(/didn't go through|Failed/)).toBeNull();
    expect(announced).toContain('This is taking longer than usual');
  }, 90_000);

  it('shows a paid invoice, and one that cannot be paid now, with the reason', async () => {
    payments.seedAttempt({ method: 'fake-card', status: 'SUCCEEDED' });
    await openCheckout('checkout-paid');
    expect(screen.getByText('This invoice is paid')).toBeOnTheScreen();
    payments.attempts.length = 0;
    payments.notPayableReason = 'ATTEMPTS_EXHAUSTED';
    await act(async () => {
      router.back();
    });
    await fireEvent.press(await screen.findByTestId('invoice-pay'));
    expect(await screen.findByTestId('checkout-not-payable')).toBeOnTheScreen();
    expect(screen.getByText('This invoice has had too many payment attempts. Please contact us to pay it.')).toBeOnTheScreen();
    expect(starts()).toHaveLength(0);
  }, 90_000);

  it('offers "Pay" only while the invoice owes', async () => {
    orders.invoice = { ...orders.invoice, status: 'PAID', balance: { amount: '0.00', currency: 'ETB' } };
    await signIn();
    await act(async () => {
      router.navigate(`/invoices/${INVOICE_ID}` as never);
    });
    await screen.findByTestId('invoice-balance');
    expect(screen.queryByTestId('invoice-pay')).toBeNull();
  }, 60_000);
});

describe('reading a waiting attempt', () => {
  it('reads only while the screen is in view and the app in the foreground, and once when it returns', async () => {
    await openCheckout();
    await choose('fake-wallet', FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-approve');
    const attemptId = payments.attempts[0].id;
    await advanceTime(5_000);
    expect(reads(attemptId)).toBe(1);

    await setAppState('background');
    await advanceTime(60_000);
    expect(reads(attemptId)).toBe(1);
    await setAppState('active');
    await settle();
    expect(reads(attemptId)).toBe(2);
    await advanceTime(5_000);
    expect(reads(attemptId)).toBe(3);

    // Another screen on top: no reads, then one when it comes back into view.
    await act(async () => {
      router.push(`/invoices/${INVOICE_ID}` as never);
    });
    await screen.findByTestId('invoice-balance');
    await advanceTime(60_000);
    expect(reads(attemptId)).toBe(3);
    await act(async () => {
      router.back();
    });
    await settle();
    expect(reads(attemptId)).toBe(4);
  }, 90_000);

  it('keeps waiting calmly when a read fails, with the reference only', async () => {
    await openCheckout();
    await choose('fake-wallet', FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-approve');
    const attemptId = payments.attempts[0].id;
    payments.failNext('GET', `/api/v1/payment-attempts/${attemptId}`, 500);
    await advanceTime(5_000);
    expect(await screen.findByTestId('attempt-unchecked')).toBeOnTheScreen();
    expect(screen.getByText('Reference: fake-payment-correlation')).toBeOnTheScreen();
    expect(screen.getByTestId('attempt-approve')).toBeOnTheScreen();
    // Read again after 10 s.
    await advanceTime(10_000);
    expect(reads(attemptId)).toBe(2);
    expect(screen.queryByTestId('attempt-unchecked')).toBeNull();
  }, 90_000);

  it('stops reading and drops the attempt when sign-out\'s wipe starts', async () => {
    await openCheckout();
    await choose('fake-wallet', FAKE_WALLET_INPUT);
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-approve');
    const attemptId = payments.attempts[0].id;
    await act(async () => {
      await mockServices.cache.clear();
    });
    await settle();
    expect(screen.queryByTestId('attempt-approve')).toBeNull();
    const before = reads(attemptId);
    await advanceTime(60_000);
    expect(reads(attemptId)).toBe(before);
  }, 90_000);
});

describe('the gateway\'s payment page', () => {
  it('opens in the in-app browser after the start and records the return once the customer closes it (iOS)', async () => {
    mockServices.nextBrowserOutcome = 'closed';
    await openCheckout();
    await choose('fake-card');
    await fireEvent.press(screen.getByTestId('pay-submit'));
    expect(await screen.findByTestId('attempt-redirect')).toBeOnTheScreen();
    await settle();
    expect(mockServices.opened).toEqual([FAKE_CHECKOUT_URL]);
    const attemptId = payments.attempts[0].id;
    expect(returns(attemptId)).toBe(1);
    expect(starts()[0].body).toEqual({ method: 'fake-card', expectedAmount: { amount: '8370.00', currency: 'ETB' }, acknowledgeEarlierAttemptAwaiting: false });

    payments.settle('VERIFICATION_PENDING');
    await advanceTime(5_000);
    expect(await screen.findByTestId('attempt-confirming')).toBeOnTheScreen();
    expect(screen.getByTestId('attempt-title')).toHaveTextContent('We are confirming your payment');
    payments.settle('SUCCEEDED');
    await advanceTime(5_000);
    expect(await screen.findByTestId('attempt-paid')).toBeOnTheScreen();
    expect(mockServices.opened).toHaveLength(1);
    expectNothingKept();
  }, 90_000);

  it('records the return with one request when the app comes back to the foreground (Android)', async () => {
    mockServices.nextBrowserOutcome = 'opened';
    await openCheckout();
    await choose('fake-card');
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-redirect');
    await settle();
    const attemptId = payments.attempts[0].id;
    expect(returns(attemptId)).toBe(0);
    await setAppState('background');
    await advanceTime(30_000);
    const readsBefore = reads(attemptId);
    await setAppState('active');
    await settle();
    expect(returns(attemptId)).toBe(1);
    expect(reads(attemptId)).toBe(readsBefore);
    // The next return is not from the page: a plain read.
    await setAppState('background');
    await setAppState('active');
    await settle();
    expect(returns(attemptId)).toBe(1);
    expect(reads(attemptId)).toBe(readsBefore + 1);
  }, 90_000);

  it('never opens a page that is not https', async () => {
    payments.seedAttempt({ method: 'fake-card', checkoutUrl: 'http://gateway.example.test/pay/plain' });
    await openCheckout('attempt-redirect');
    await fireEvent.press(screen.getByTestId('attempt-open-page'));
    expect(await screen.findByTestId('attempt-open-failed')).toHaveTextContent("We couldn't open the payment page. Try again.");
    expect(mockServices.opened).toEqual([]);
  }, 60_000);

  it('does not open the page by itself when the customer comes back to a payment under way', async () => {
    payments.seedAttempt({ method: 'fake-card', customerAction: 'REDIRECT', checkoutUrl: FAKE_CHECKOUT_URL });
    await openCheckout('attempt-redirect');
    await settle();
    expect(mockServices.opened).toEqual([]);
    await fireEvent.press(screen.getByTestId('attempt-open-page'));
    await settle();
    expect(mockServices.opened).toEqual([FAKE_CHECKOUT_URL]);
  }, 60_000);

  it('records the return once when the page closes while a read is in flight (iOS)', async () => {
    const page = heldBrowser();
    await openCheckout();
    await choose('fake-card');
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-redirect');
    await settle();
    expect(page.opened).toEqual([FAKE_CHECKOUT_URL]);
    const attemptId = payments.attempts[0].id;
    // A poll is on its way when the customer closes the page.
    const held = backend.holdNextAnswer('GET', ATTEMPT_PATH(attemptId));
    await advanceTime(5_000);
    await act(async () => {
      await held.handled;
    });
    await page.close('closed');
    expect(returns(attemptId)).toBe(0);
    await act(async () => {
      held.release();
    });
    await settle();
    expect(returns(attemptId)).toBe(1);
    // Once: the next reads are plain reads.
    await advanceTime(5_000);
    await advanceTime(5_000);
    expect(returns(attemptId)).toBe(1);
    expect(reads(attemptId)).toBeGreaterThanOrEqual(2);
  }, 90_000);

  it('does not take the app going inactive and active again for the return while the page is open (iOS)', async () => {
    const page = heldBrowser();
    await openCheckout();
    await choose('fake-card');
    await fireEvent.press(screen.getByTestId('pay-submit'));
    await screen.findByTestId('attempt-redirect');
    await settle();
    const attemptId = payments.attempts[0].id;
    // The notification centre or the app switcher, over the open page.
    await setAppState('inactive');
    await setAppState('active');
    await settle();
    expect(returns(attemptId)).toBe(0);
    await page.close('closed');
    expect(returns(attemptId)).toBe(1);
  }, 90_000);
});
