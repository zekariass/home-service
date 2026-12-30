// A fake of billing's customer checkout for tests (billing.yaml getMyInvoiceCheckout,
// startMyPaymentAttempt, getMyPaymentAttempt, recordMyPaymentAttemptReturn), plugged into the
// FakeBackend. It follows the contract's RETRY rules: the same Idempotency-Key and body get the
// first final answer again (the attempt it created, never a second one); the same key with
// another body is 422 `idempotency-key-reused`; the key's fingerprint leaves
// `acknowledgeEarlierAttemptAwaiting` out; 5xx, 429 and the 409s concurrent-change,
// payment-in-progress and earlier-payment-awaiting are not kept. A start while an attempt awaits
// the customer, without the flag, is 409 earlier-payment-awaiting; while one is processing, 409
// payment-in-progress; with another `expectedAmount` than what is owed, 409
// payment-amount-changed. A test moves an attempt on (`settle`) and can make the next request to
// a path fail (`failNext`). Every number, amount and URL here is fake (illustrative, Design §5.2).
import type { Checkout, CustomerPaymentAttempt, PaymentMethod, PaymentStatus } from '@/payments/payments-api';

import type { FakeRequest } from './fake-backend';
import { INVOICE_ID } from './fake-orders';
import { jsonResponse } from './test-services';

/** An answer as it comes over the network: a new copy at every read. */
function wire(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return jsonResponse(status, JSON.stringify(body), headers);
}

/** The fake gateway's hosted page: a credential for one payment. A test asserts it reaches no log or cache. */
export const FAKE_CHECKOUT_URL = 'https://gateway.example.test/pay/fake-session-0123456789';
/** The number the fake customer types for a mobile-money prompt, and its E.164 form. */
export const FAKE_WALLET_INPUT = '0911000077';
export const FAKE_WALLET_E164 = '+251911000077';

export const FAKE_METHODS: readonly PaymentMethod[] = [
  {
    code: 'fake-wallet',
    group: 'MOBILE_MONEY',
    names: [
      { language: 'en', name: 'Fake wallet' },
      { language: 'am', name: 'የሙከራ ቦርሳ' },
    ],
    customerAction: 'APPROVE_ON_PHONE',
    requiresPhoneNumber: true,
    customerActionTimeoutSeconds: 300,
  },
  {
    code: 'fake-card',
    group: 'CARD',
    names: [
      { language: 'en', name: 'Fake card' },
      { language: 'am', name: 'የሙከራ ካርድ' },
    ],
    customerAction: 'REDIRECT',
    requiresPhoneNumber: false,
  },
];

const NOT_FINAL: readonly PaymentStatus[] = ['CREATED', 'AWAITING_CUSTOMER_ACTION', 'PROCESSING', 'VERIFICATION_PENDING'];

interface KeptKey {
  readonly fingerprint: string;
  /** The attempt this key created, or the final refusal kept for it. */
  readonly attemptId?: string;
  readonly refusal?: { readonly status: number; readonly body: unknown };
}

export class FakePayments {
  /** What is owed. A test changes it to make a start's `expectedAmount` out of date. */
  amountToPay = { amount: '8370.00', currency: 'ETB' };
  methods: readonly PaymentMethod[] = FAKE_METHODS;
  /** Seconds the server asks clients to wait between reads of a waiting attempt; undefined sends none. */
  pollAfterSeconds: number | undefined = 5;
  /** NOT_PAYABLE with this reason, when set. */
  notPayableReason: Checkout['notPayableReason'] | undefined;
  /** Attempts, newest first. */
  readonly attempts: CustomerPaymentAttempt[] = [];
  /** How many times each attempt's return was recorded. */
  readonly returns = new Map<string, number>();
  private readonly keys = new Map<string, KeptKey>();
  private readonly failures: { readonly method: string; readonly path: string; readonly status: number; readonly type?: string; readonly headers?: Record<string, string> }[] = [];
  private counter = 0;

  constructor(private readonly now: () => Date) {}

  /** The next request to this path gets this status, without being handled. */
  failNext(method: string, path: string, status: number, type?: string, headers?: Record<string, string>): void {
    this.failures.push({ method, path, status, type, headers });
  }

  /** Moves an attempt (the newest by default) to a final or later status, as the gateway's answer would. */
  settle(status: PaymentStatus, failureReason?: CustomerPaymentAttempt['failureReason'], attemptId = this.attempts[0]?.id): void {
    const index = this.attempts.findIndex((attempt) => attempt.id === attemptId);
    if (index < 0) {
      throw new Error('No such attempt');
    }
    const current = this.attempts[index]!;
    this.attempts[index] = {
      ...current,
      status,
      ...(failureReason === undefined ? {} : { failureReason }),
      ...(status === 'SUCCEEDED' ? { confirmedAt: this.now().toISOString() } : {}),
    };
  }

  /** An attempt that already exists, for example one started on another device. */
  seedAttempt(attempt: Partial<CustomerPaymentAttempt> & Pick<CustomerPaymentAttempt, 'method'>): CustomerPaymentAttempt {
    const method = this.methods.find((item) => item.code === attempt.method) ?? FAKE_METHODS[0]!;
    const created: CustomerPaymentAttempt = {
      id: this.attemptId(),
      status: 'AWAITING_CUSTOMER_ACTION',
      customerAction: method.customerAction,
      amount: { ...this.amountToPay },
      createdAt: this.now().toISOString(),
      ...attempt,
    };
    this.attempts.unshift(created);
    return created;
  }

  checkout(): Checkout {
    const paid = this.attempts.some((attempt) => attempt.status === 'SUCCEEDED');
    const pending = this.attempts.some((attempt) => NOT_FINAL.includes(attempt.status));
    const state: Checkout['state'] = paid ? 'PAID' : this.notPayableReason !== undefined ? 'NOT_PAYABLE' : pending ? 'IN_PROGRESS' : 'PAYABLE';
    return {
      marketCode: 'ET',
      invoice: {
        id: INVOICE_ID,
        number: 'INV-TEST-0002',
        kind: 'PERIOD',
        status: paid ? 'PAID' : 'DUE',
        total: { amount: '8370.00', currency: 'ETB' },
        balance: paid ? { amount: '0.00', currency: 'ETB' } : { ...this.amountToPay },
        dueAt: '2027-01-15T05:00:00Z',
        lines: [{ lineNumber: 1, item: 'VISIT', quantity: 1, unitAmount: { amount: '8370.00', currency: 'ETB' }, amount: { amount: '8370.00', currency: 'ETB' } }],
      },
      state,
      ...(state === 'NOT_PAYABLE' ? { notPayableReason: this.notPayableReason } : {}),
      ...(state === 'PAYABLE' || state === 'IN_PROGRESS' ? { amountToPay: { ...this.amountToPay } } : {}),
      attempts: this.attempts.map((attempt) => ({ ...attempt })),
      methods: state === 'PAYABLE' || state === 'IN_PROGRESS' ? this.methods.map((method) => ({ ...method })) : [],
      ...(pending && this.pollAfterSeconds !== undefined ? { pollAfterSeconds: this.pollAfterSeconds } : {}),
    };
  }

  private attemptId(): string {
    this.counter += 1;
    return `0195c0de-0000-7000-8000-0000000006${String(this.counter).padStart(2, '0')}`;
  }

  private progress(attempt: CustomerPaymentAttempt) {
    const checkoutState = this.checkout().state;
    return {
      attempt: { ...attempt },
      checkoutState,
      ...(NOT_FINAL.includes(attempt.status) && this.pollAfterSeconds !== undefined ? { pollAfterSeconds: this.pollAfterSeconds } : {}),
    };
  }

  private problem(status: number, type?: string, extra: Record<string, unknown> = {}, headers: Record<string, string> = {}): Response {
    return wire(status, { title: 'Problem', status, correlationId: 'fake-payment-correlation', ...(type === undefined ? {} : { type }), ...extra }, headers);
  }

  /** Answers the checkout paths of this invoice and its attempts, or undefined for any other path. */
  handle(request: FakeRequest, signedIn: boolean): Response | undefined {
    const { method, path } = request;
    const ours = path === `/api/v1/invoices/${INVOICE_ID}/checkout` || path === `/api/v1/invoices/${INVOICE_ID}/payment-attempts` || path.startsWith('/api/v1/payment-attempts/');
    if (!ours) return undefined;
    if (!signedIn) return this.problem(401);
    const failure = this.failures.findIndex((item) => item.method === method && item.path === path);
    if (failure >= 0) {
      const { status, type, headers } = this.failures.splice(failure, 1)[0]!;
      return this.problem(status, type, {}, headers);
    }
    if (method === 'GET' && path === `/api/v1/invoices/${INVOICE_ID}/checkout`) return wire(200, this.checkout());
    if (method === 'POST' && path === `/api/v1/invoices/${INVOICE_ID}/payment-attempts`) return this.start(request);
    const match = /^\/api\/v1\/payment-attempts\/([^/]+)(\/return)?$/.exec(path);
    const attempt = match === null ? undefined : this.attempts.find((item) => item.id === match[1]);
    if (attempt === undefined) return this.problem(404);
    if (method === 'GET' && match![2] === undefined) return wire(200, this.progress(attempt));
    if (method === 'POST' && match![2] === '/return') {
      this.returns.set(attempt.id, (this.returns.get(attempt.id) ?? 0) + 1);
      return wire(200, this.progress(attempt));
    }
    return this.problem(404);
  }

  private start(request: FakeRequest): Response {
    const key = request.headers['idempotency-key'];
    if (key === undefined) return this.problem(400);
    const body = (request.body ?? {}) as { method?: string; expectedAmount?: { amount: string; currency: string }; phoneNumber?: string; acknowledgeEarlierAttemptAwaiting?: boolean };
    const { acknowledgeEarlierAttemptAwaiting: acknowledged = false, ...fingerprinted } = body;
    const fingerprint = JSON.stringify(fingerprinted);
    const kept = this.keys.get(key);
    if (kept !== undefined) {
      if (kept.fingerprint !== fingerprint) return this.problem(422, 'urn:home-service:problem:idempotency-key-reused');
      if (kept.attemptId !== undefined) {
        const attempt = this.attempts.find((item) => item.id === kept.attemptId)!;
        return wire(201, this.progress(attempt));
      }
      if (kept.refusal !== undefined) return wire(kept.refusal.status, kept.refusal.body);
    }
    const refuse = (status: number, refusal: Record<string, unknown>) => {
      const answer = { title: 'Problem', status, correlationId: 'fake-payment-correlation', ...refusal };
      this.keys.set(key, { fingerprint, refusal: { status, body: answer } });
      return wire(status, answer);
    };
    const checkout = this.checkout();
    if (checkout.state === 'PAID' || checkout.state === 'NOT_PAYABLE') return refuse(409, { type: 'urn:home-service:problem:payment-state-conflict' });
    const method = this.methods.find((item) => item.code === body.method);
    if (method === undefined) return refuse(422, { errors: [{ pointer: '/method', code: 'method_not_available' }] });
    if (method.requiresPhoneNumber && body.phoneNumber === undefined) return refuse(422, { errors: [{ pointer: '/phoneNumber', code: 'phone_number_required' }] });
    if (!method.requiresPhoneNumber && body.phoneNumber !== undefined) return refuse(422, { errors: [{ pointer: '/phoneNumber', code: 'phone_number_invalid' }] });
    // Not kept: the client reloads, or resends with the same key.
    if (body.expectedAmount?.amount !== this.amountToPay.amount || body.expectedAmount?.currency !== this.amountToPay.currency) {
      return this.problem(409, 'urn:home-service:problem:payment-amount-changed');
    }
    if (this.attempts.some((item) => item.status === 'PROCESSING' || item.status === 'VERIFICATION_PENDING')) {
      return this.problem(409, 'urn:home-service:problem:payment-in-progress');
    }
    const awaiting = this.attempts.filter((item) => item.status === 'CREATED' || item.status === 'AWAITING_CUSTOMER_ACTION');
    if (awaiting.length > 0 && !acknowledged) {
      return this.problem(409, 'urn:home-service:problem:earlier-payment-awaiting', { earlierAttempts: awaiting.map((item) => ({ method: item.method, channel: 'SIGNED_IN' })) });
    }
    const now = this.now().getTime();
    const attempt: CustomerPaymentAttempt = {
      id: this.attemptId(),
      status: 'AWAITING_CUSTOMER_ACTION',
      method: method.code,
      customerAction: method.customerAction,
      amount: { ...this.amountToPay },
      ...(method.customerAction === 'REDIRECT' ? { checkoutUrl: FAKE_CHECKOUT_URL } : {}),
      ...(body.phoneNumber !== undefined ? { phoneNumberMasked: `+251*******${body.phoneNumber.slice(-2)}` } : {}),
      ...(method.customerAction === 'APPROVE_ON_PHONE' ? { customerActionExpiresAt: new Date(now + (method.customerActionTimeoutSeconds ?? 300) * 1000).toISOString() } : {}),
      createdAt: new Date(now).toISOString(),
    };
    this.attempts.unshift(attempt);
    this.keys.set(key, { fingerprint, attemptId: attempt.id });
    return wire(201, this.progress(attempt));
  }
}
