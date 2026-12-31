// The pay flow's rules without a server (billing.yaml RETRY, THE PAYMENT STATUS, STATUS POLLING;
// Design §10.5). Each guard here has a test that fails without it.
import { ApiError } from '@/api/client';
import { NotSignedInError } from '@/session/access-tokens';

import {
  attemptScreen,
  canPayInvoice,
  countdown,
  failedPayState,
  idlePayState,
  keepsKey,
  methodInitials,
  paymentErrorOf,
  pollSeconds,
  reloadNoticeOf,
  retryReadSeconds,
  safeCheckoutUrl,
  startInput,
  type PayRequest,
  type PayState,
} from '../model';
import { PAYMENT_PROBLEMS, type CustomerPaymentAttempt, type PaymentMethod } from '../payments-api';

const http = (status: number, type?: string, extra: Record<string, unknown> = {}, retryAfterSeconds?: number) =>
  new ApiError('http', `POST answered ${status}`, {
    status,
    problem: { title: 'Problem', status, correlationId: 'test-ref', ...(type === undefined ? {} : { type }), ...extra } as never,
    retryAfterSeconds,
  });
const lost = () => new ApiError('timeout', 'POST timed out');
const refused = () => new ApiError('network', 'POST failed: no response');

const SENT: PayRequest = {
  key: 'key-first-0000000001',
  input: { method: 'fake-wallet', expectedAmount: { amount: '8370.00', currency: 'ETB' }, phoneNumber: '+251911000077', acknowledgeEarlierAttemptAwaiting: false },
};

let ids = 0;
const newKey = () => `key-new-${String(++ids).padStart(12, '0')}`;

/** The state after the first request of SENT got this answer. */
function afterFirst(error: unknown): PayState {
  return failedPayState(idlePayState(SENT.key), error, SENT, newKey);
}

describe('paymentErrorOf', () => {
  it('treats every answer the app could not read as an unknown outcome, never "could not start"', () => {
    expect(paymentErrorOf(lost())).toBe('unknownOutcome');
    // The app cannot tell a refused connection from a lost answer: both keep the key.
    expect(paymentErrorOf(refused())).toBe('unknownOutcome');
    expect(paymentErrorOf(new ApiError('invalid-response', 'unreadable'))).toBe('unknownOutcome');
    expect(paymentErrorOf(http(500))).toBe('unknownOutcome');
    expect(paymentErrorOf(http(502))).toBe('unknownOutcome');
    expect(paymentErrorOf(http(503))).toBe('unknownOutcome');
  });

  it('names the contract problems', () => {
    expect(paymentErrorOf(http(503, PAYMENT_PROBLEMS.gatewayUnavailable))).toBe('gatewayUnavailable');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.earlierAwaiting))).toBe('earlierAwaiting');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.amountChanged))).toBe('amountChanged');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.inProgress))).toBe('inProgress');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.attemptsExhausted))).toBe('attemptsExhausted');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.requestInProgress))).toBe('requestInProgress');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.concurrentChange))).toBe('concurrentChange');
    expect(paymentErrorOf(http(409, PAYMENT_PROBLEMS.stateConflict))).toBe('stateChanged');
    expect(paymentErrorOf(http(422, PAYMENT_PROBLEMS.keyReused))).toBe('keyReused');
    expect(paymentErrorOf(http(422))).toBe('invalid');
    expect(paymentErrorOf(http(429))).toBe('tooManyRequests');
    expect(paymentErrorOf(http(401))).toBe('sessionEnded');
    expect(paymentErrorOf(new NotSignedInError())).toBe('sessionEnded');
    expect(paymentErrorOf(http(403))).toBe('generic');
  });

  it('keeps the key only while the start may have created an attempt', () => {
    expect(keepsKey('unknownOutcome')).toBe(true);
    expect(keepsKey('gatewayUnavailable')).toBe(true);
    expect(keepsKey('requestInProgress')).toBe(true);
    for (const settled of ['invalid', 'keyReused', 'tooManyRequests', 'concurrentChange', 'generic', 'earlierAwaiting'] as const) {
      expect(keepsKey(settled)).toBe(false);
    }
  });
});

describe('failedPayState: the Idempotency-Key', () => {
  it.each([
    ['a lost answer', lost()],
    ['a refused connection', refused()],
    ['a 500', http(500)],
    ['a 503 gateway unavailable', http(503, PAYMENT_PROBLEMS.gatewayUnavailable, {}, 30)],
    ['a 409 request in progress', http(409, PAYMENT_PROBLEMS.requestInProgress)],
  ])('after %s, locks the same request with the same key', (_name, error) => {
    const state = afterFirst(error);
    expect(state.locked).toEqual(SENT);
    expect(state.key).toBe(SENT.key);
    expect(state.uncertain).toBe(true);
  });

  it.each([
    ['a 429', http(429, undefined, {}, 120), 'tooManyRequests'],
    ['a 403', http(403), 'unknownOutcome'],
    ['a 409 concurrent change', http(409, PAYMENT_PROBLEMS.concurrentChange), 'unknownOutcome'],
    ['a refused connection', refused(), 'unknownOutcome'],
    ['a 401', http(401), 'sessionEnded'],
  ])('once the key is uncertain, %s does not renew it, and never says the payment did not start', (_name, error, shown) => {
    const uncertain = afterFirst(http(500));
    const state = failedPayState(uncertain, error, uncertain.locked!, newKey);
    expect(state.locked).toEqual(SENT);
    expect(state.key).toBe(SENT.key);
    expect(state.uncertain).toBe(true);
    expect(state.error).toBe(shown);
    expect(state.error).not.toBe('generic');
  });

  it('a 422 settles an uncertain key: the next request gets a new key', () => {
    const uncertain = afterFirst(lost());
    for (const error of [http(422), http(422, PAYMENT_PROBLEMS.keyReused)]) {
      const state = failedPayState(uncertain, error, uncertain.locked!, newKey);
      expect(state.locked).toBeNull();
      expect(state.uncertain).toBe(false);
      expect(state.key).not.toBe(SENT.key);
    }
  });

  it('without an uncertain key, a refusal settles it: a 429 gives a new key and the form', () => {
    const state = afterFirst(http(429, undefined, {}, 120));
    expect(state.locked).toBeNull();
    expect(state.uncertain).toBe(false);
    expect(state.key).not.toBe(SENT.key);
    expect(state.retryAfterSeconds).toBe(120);
  });

  it('a reload error gives a new key and no locked request', () => {
    const state = afterFirst(http(409, PAYMENT_PROBLEMS.amountChanged));
    expect(reloadNoticeOf(state.error)).toBe('amountChanged');
    expect(state.locked).toBeNull();
    expect(state.key).not.toBe(SENT.key);
  });

  it('shows the 422 field errors at their fields', () => {
    const state = afterFirst(http(422, undefined, { errors: [{ code: 'phone_number_invalid' }, { code: 'method_not_available' }] }));
    expect(state.fieldErrors).toEqual({ phone: 'phoneInvalid', method: 'methodNotAvailable' });
  });

  it('only the correlation reference of a problem is kept, never its text', () => {
    const state = afterFirst(http(500, undefined, { detail: 'Gateway said: card 4111 declined' }));
    expect(state.reference).toBe('test-ref');
    expect(JSON.stringify(state)).not.toContain('4111');
  });
});

describe('failedPayState: the earlier-payment warning comes before a second charge', () => {
  const earlier = http(409, PAYMENT_PROBLEMS.earlierAwaiting, { earlierAttempts: [{ method: 'fake-wallet', channel: 'SIGNED_IN' }, { method: 'x', channel: 'NOT_A_CHANNEL' }] });

  it('locks the same request with the same key and the acknowledgement flag, to be sent only on the customer\'s press', () => {
    const state = afterFirst(earlier);
    expect(state.error).toBe('earlierAwaiting');
    expect(state.key).toBe(SENT.key);
    expect(state.locked).toEqual({ key: SENT.key, input: { ...SENT.input, acknowledgeEarlierAttemptAwaiting: true } });
    // Only what the contract names, nothing invented.
    expect(state.earlierAttempts).toEqual([{ method: 'fake-wallet', channel: 'SIGNED_IN' }]);
    // The first request was answered: this key created nothing.
    expect(state.uncertain).toBe(false);
  });

  it('keeps an uncertain key uncertain through the warning', () => {
    const uncertain = afterFirst(lost());
    const state = failedPayState(uncertain, earlier, uncertain.locked!, newKey);
    expect(state.uncertain).toBe(true);
    expect(state.locked?.key).toBe(SENT.key);
  });

  it('keeps the acknowledgement when the acknowledged request gets no clear answer', () => {
    const warned = afterFirst(earlier);
    const state = failedPayState(warned, http(503, PAYMENT_PROBLEMS.gatewayUnavailable), warned.locked!, newKey);
    expect(state.locked?.input.acknowledgeEarlierAttemptAwaiting).toBe(true);
    expect(state.locked?.key).toBe(SENT.key);
  });
});

describe('startInput', () => {
  const wallet: PaymentMethod = { code: 'fake-wallet', group: 'MOBILE_MONEY', names: [], customerAction: 'APPROVE_ON_PHONE', requiresPhoneNumber: true };
  const card: PaymentMethod = { code: 'fake-card', group: 'CARD', names: [], customerAction: 'REDIRECT', requiresPhoneNumber: false };
  const amount = { amount: '8370.00', currency: 'ETB' };
  const toE164 = (input: string) => (input === '0911000077' ? '+251911000077' : undefined);

  it('sends the phone number only for a method that prompts one, and never acknowledges by itself', () => {
    expect(startInput({ method: card, phoneInput: '0911000077' }, amount, toE164)).toEqual({
      ok: true,
      input: { method: 'fake-card', expectedAmount: amount, acknowledgeEarlierAttemptAwaiting: false },
    });
    expect(startInput({ method: wallet, phoneInput: '0911000077' }, amount, toE164)).toEqual({
      ok: true,
      input: { method: 'fake-wallet', expectedAmount: amount, phoneNumber: '+251911000077', acknowledgeEarlierAttemptAwaiting: false },
    });
  });

  it('asks for what is missing before sending anything', () => {
    expect(startInput({ method: undefined, phoneInput: '' }, amount, toE164)).toEqual({ ok: false, fieldErrors: { method: 'methodRequired' } });
    expect(startInput({ method: wallet, phoneInput: ' ' }, amount, toE164)).toEqual({ ok: false, fieldErrors: { phone: 'phoneRequired' } });
    expect(startInput({ method: wallet, phoneInput: '12' }, amount, toE164)).toEqual({ ok: false, fieldErrors: { phone: 'phoneInvalid' } });
  });
});

describe('the attempt screens', () => {
  const NOW = Date.parse('2027-01-11T04:40:00Z');
  const attempt = (patch: Partial<CustomerPaymentAttempt>): CustomerPaymentAttempt => ({
    id: 'a',
    status: 'AWAITING_CUSTOMER_ACTION',
    method: 'fake-wallet',
    customerAction: 'APPROVE_ON_PHONE',
    amount: { amount: '8370.00', currency: 'ETB' },
    createdAt: '2027-01-11T04:35:00Z',
    ...patch,
  });

  it('a countdown that ran out is "taking longer", never failed', () => {
    const running = attempt({ customerActionExpiresAt: '2027-01-11T04:41:00Z' });
    expect(attemptScreen({ attempt: running, checkoutState: 'IN_PROGRESS' }, NOW)).toBe('approve');
    expect(countdown(running.customerActionExpiresAt, NOW)).toEqual({ minutes: 1, seconds: 0 });
    expect(attemptScreen({ attempt: running, checkoutState: 'IN_PROGRESS' }, NOW + 61_000)).toBe('takingLonger');
    expect(countdown(running.customerActionExpiresAt, NOW + 61_000)).toBeNull();
    // Only the gateway's answer fails it.
    expect(attemptScreen({ attempt: { ...running, status: 'FAILED' }, checkoutState: 'PAYABLE' }, NOW)).toBe('failed');
  });

  it('shows paid when another attempt paid the invoice', () => {
    expect(attemptScreen({ attempt: attempt({ status: 'EXPIRED' }), checkoutState: 'PAID' }, NOW)).toBe('paid');
    expect(attemptScreen({ attempt: attempt({ status: 'EXPIRED' }), checkoutState: 'PAYABLE' }, NOW)).toBe('expired');
    expect(attemptScreen({ attempt: attempt({ customerAction: 'REDIRECT' }), checkoutState: 'IN_PROGRESS' }, NOW)).toBe('redirect');
    expect(attemptScreen({ attempt: attempt({ status: 'VERIFICATION_PENDING' }), checkoutState: 'IN_PROGRESS' }, NOW)).toBe('confirming');
  });

  it('polls every pollAfterSeconds, kept between 5 and 60 seconds, 10 without one', () => {
    expect(pollSeconds(undefined)).toBe(10);
    expect(pollSeconds(1)).toBe(5);
    expect(pollSeconds(7)).toBe(7);
    expect(pollSeconds(3600)).toBe(60);
    expect(pollSeconds(Number.NaN)).toBe(10);
  });

  it('reads again after a failed read after the Retry-After, kept between 5 and 60 seconds, 10 without one', () => {
    expect(retryReadSeconds(undefined)).toBe(10);
    expect(retryReadSeconds(0)).toBe(5);
    expect(retryReadSeconds(30)).toBe(30);
    expect(retryReadSeconds(3600)).toBe(60);
    expect(retryReadSeconds(Number.NaN)).toBe(10);
  });

  it('opens only an https gateway page without credentials', () => {
    expect(safeCheckoutUrl('https://gateway.example.test/pay/abc')).toBe('https://gateway.example.test/pay/abc');
    expect(safeCheckoutUrl('http://gateway.example.test/pay/abc')).toBeNull();
    expect(safeCheckoutUrl('https://user:secret@gateway.example.test/pay')).toBeNull();
    expect(safeCheckoutUrl('javascript:alert(1)')).toBeNull();
    expect(safeCheckoutUrl('homemobile://pay')).toBeNull();
    expect(safeCheckoutUrl('not a url')).toBeNull();
    expect(safeCheckoutUrl(undefined)).toBeNull();
  });

  it('offers to pay an invoice that owes, read from its status and balance strings only', () => {
    expect(canPayInvoice({ status: 'DUE', balance: { amount: '8370.00', currency: 'ETB' } })).toBe(true);
    expect(canPayInvoice({ status: 'OVERDUE', balance: { amount: '0.00', currency: 'ETB' } })).toBe(false);
    expect(canPayInvoice({ status: 'PAID', balance: { amount: '10.00', currency: 'ETB' } })).toBe(false);
    expect(canPayInvoice({ status: 'DRAFT', balance: { amount: '10.00', currency: 'ETB' } })).toBe(false);
  });

  it('puts initials in the logo slot', () => {
    expect(methodInitials('Fake wallet')).toBe('FW');
    expect(methodInitials('telebirr')).toBe('TE');
  });
});
