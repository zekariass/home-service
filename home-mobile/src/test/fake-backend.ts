// A fake of the backend the customer app talks to, for tests: identity's phone sign-in with
// rotating, device-bound refresh tokens (identity.yaml; the real rules are in
// home-service-api's identity module and SessionTokensIntegrationTest), the customer account
// (customer.yaml, planned operations) and the reference data (markets.yaml).
//
// The network can be made slow (`latencyMs`); a request can fail before it reaches the server
// (`failNextRequest`); and answers can be LOST: the server handles the request, then the answer
// never arrives (`loseNextAnswer`), which is what a timeout on 3G looks like. An answer can also
// be held back until the test releases it (`holdNextAnswer`). Like the real backend
// (SessionTokensIntegrationTest), signing in again on the same device replaces the previous
// session, and a refresh keeps the session's step-up. Idempotency-Keys follow the contract
// (fulfilment.yaml `IdempotencyKey`): the same key and body get the first final answer again,
// 4xx included; the same key with another body is 422 `idempotency-key-reused`; 5xx, 429 and
// 409 `concurrent-change` are not kept. Every name, number and address here is fake.
import type { FakeOrders } from './fake-orders';
import type { FakePayments } from './fake-payments';
import { jsonResponse, testCategories, testCities, testMarket } from './test-services';

export const FAKE_CODE = '424242';
export const FAKE_PHONE = '+251900000012';
export const FAKE_ACCOUNT_ID = '0195c0de-0000-7000-8000-0000000000c1';

export const testAddressSchema = {
  fields: [
    { key: 'location', inputType: 'LOCATION', required: true, maxLength: null, labels: [{ language: 'en', text: 'Map pin' }, { language: 'am', text: 'የካርታ ምልክት' }] },
    { key: 'city', inputType: 'CITY', required: true, maxLength: null, labels: [{ language: 'en', text: 'City' }, { language: 'am', text: 'ከተማ' }] },
    { key: 'sub_city', inputType: 'SUB_CITY', required: true, maxLength: null, labels: [{ language: 'en', text: 'Sub-city' }, { language: 'am', text: 'ክፍለ ከተማ' }] },
    { key: 'woreda', inputType: 'TEXT', required: true, maxLength: 20, labels: [{ language: 'en', text: 'Woreda' }, { language: 'am', text: 'ወረዳ' }] },
    { key: 'house_number', inputType: 'TEXT', required: false, maxLength: 20, labels: [{ language: 'en', text: 'House number' }, { language: 'am', text: 'የቤት ቁጥር' }] },
    { key: 'landmark', inputType: 'TEXT', required: true, maxLength: 200, labels: [{ language: 'en', text: 'Landmark' }, { language: 'am', text: 'መለያ ቦታ' }] },
  ],
};

export const testSubCities = {
  items: [{ id: '01a2a7ec-2203-7072-8f15-adc36221eb3e', name: 'Bole', names: [{ language: 'en', text: 'Bole' }, { language: 'am', text: 'ቦሌ' }] }],
};

interface Challenge {
  readonly id: string;
  readonly phone: string;
  attempts: number;
  used: boolean;
}

interface SessionRecord {
  readonly id: string;
  readonly deviceId: string;
  /** The one refresh token that may be used next. */
  current: string;
  /** Every token of the session's family that was used up. */
  readonly used: Set<string>;
  revoked: boolean;
  /** Verified with a step-up code: kept by later refreshes (identity.yaml `verifyStepUpChallenge`). */
  steppedUp: boolean;
}

interface Address {
  id: string;
  label: string;
  values: Record<string, string>;
  isDefault: boolean;
  lockVersion: number;
}

export interface FakeRequest {
  readonly method: string;
  readonly path: string;
  readonly headers: Readonly<Record<string, string>>;
  readonly body: unknown;
  /** False when the request failed before it reached the server (`failNextRequest`). */
  readonly reached: boolean;
}

type Matcher = { readonly method: string; readonly path: string };

export class FakeBackend {
  /** Every request the server received (lost answers included), in order. */
  readonly requests: FakeRequest[] = [];
  latencyMs = 0;
  /** Answers to lose, by method and path: the server handles the request, the answer never reaches the app. */
  private readonly toLose: Matcher[] = [];
  /** Requests to fail before they reach the server. */
  private readonly toFail: Matcher[] = [];
  /** Answers to hold back until released. */
  private readonly toHold: (Matcher & { readonly gate: Promise<void>; readonly arrived: () => void })[] = [];
  /** Changes the next refresh answer (a server or proxy answering for another session). */
  tamperNextRefresh: ((answer: Record<string, unknown>) => Record<string, unknown>) | undefined;
  /** Wrong codes per phone before it is locked (the real limits are configuration). */
  lockAfterWrongCodes = 3;
  lockSeconds = 900;
  /** Seconds the client must wait before asking for another code. */
  resendSeconds = 60;
  /** Access-token lifetime, in seconds. */
  accessSeconds = 600;
  stepUpRequiredForEmail = true;
  /** Saved addresses allowed per customer (the real limit is configuration). */
  addressLimit = Number.POSITIVE_INFINITY;

  private readonly challenges = new Map<string, Challenge>();
  private readonly wrongCodes = new Map<string, number>();
  private readonly sessions = new Map<string, SessionRecord>();
  /** Access token -> session ID and whether it carries a fresh step-up. */
  private readonly accessTokens = new Map<string, { readonly sessionId: string; readonly steppedUp: boolean }>();
  /** Idempotency-Key -> the request it was first used for, and the final answer kept for it. */
  private readonly idempotency = new Map<string, { readonly fingerprint: string; readonly status: number; readonly body: unknown }>();
  private counter = 0;
  profile: Record<string, unknown> | null = null;
  readonly addresses: Address[] = [];
  /** The customer's orders, visits, invoices and receipts, when a test plugs them in (fake-orders.ts). */
  orders: FakeOrders | undefined;
  /** The checkout of the fake invoice, when a test plugs it in (fake-payments.ts). */
  payments: FakePayments | undefined;

  constructor(private readonly now: () => Date) {}

  /** The refresh tokens the server has issued, in order: what a thief could have copied. */
  readonly issuedRefreshTokens: string[] = [];

  /** Loses the answer to the next such request. */
  loseNextAnswer(method: string, path: string): void {
    this.toLose.push({ method, path });
  }

  /** Fails the next such request before it reaches the server (no connection). */
  failNextRequest(method: string, path: string): void {
    this.toFail.push({ method, path });
  }

  /**
   * Handles the next such request at once but holds its answer back. `handled` resolves when the
   * server has handled it; `release` lets the answer go.
   */
  holdNextAnswer(method: string, path: string): { readonly handled: Promise<void>; readonly release: () => void } {
    let release: () => void = () => undefined;
    let arrived: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => (release = resolve));
    const handled = new Promise<void>((resolve) => (arrived = resolve));
    this.toHold.push({ method, path, gate, arrived });
    return { handled, release: () => release() };
  }

  /** A session signed in earlier on `deviceId`, whose next refresh token is `refreshToken`. */
  seedSession(sessionId: string, refreshToken: string, deviceId: string): void {
    this.sessions.set(sessionId, { id: sessionId, deviceId, current: refreshToken, used: new Set(), revoked: false, steppedUp: false });
    this.issuedRefreshTokens.push(refreshToken);
  }

  sessionRevoked(): boolean {
    return [...this.sessions.values()].some((session) => session.revoked);
  }

  /** The fetch the app's API client uses. */
  readonly fetch = jest.fn(async (url: string, init: RequestInit = {}) => {
    const parsed = new URL(url);
    const headers = Object.fromEntries(Object.entries((init.headers ?? {}) as Record<string, string>).map(([name, value]) => [name.toLowerCase(), value]));
    const method = init.method ?? 'GET';
    const take = (list: Matcher[]) => {
      const index = list.findIndex((item) => item.method === method && item.path === parsed.pathname);
      return index < 0 ? undefined : list.splice(index, 1)[0];
    };
    const fail = take(this.toFail) !== undefined;
    const request: FakeRequest = {
      method,
      path: parsed.pathname,
      headers,
      body: typeof init.body === 'string' ? JSON.parse(init.body) : undefined,
      reached: !fail,
    };
    this.requests.push(request);
    await this.wait(init.signal ?? undefined);
    if (fail) {
      throw new TypeError('Network request failed');
    }
    const response = this.handle(request, parsed.searchParams);
    const hold = take(this.toHold) as (typeof this.toHold)[number] | undefined;
    if (hold !== undefined) {
      hold.arrived();
      await hold.gate;
    }
    if (take(this.toLose) !== undefined) {
      // Handled, but the answer is lost: the app's timeout ends the attempt.
      return new Promise<Response>((_resolve, reject) => {
        init.signal?.addEventListener('abort', () => reject(new Error('aborted')), { once: true });
      });
    }
    return response;
  });

  private wait(signal: AbortSignal | undefined): Promise<void> {
    if (this.latencyMs === 0) {
      return Promise.resolve();
    }
    return new Promise((resolve, reject) => {
      const timer = setTimeout(resolve, this.latencyMs);
      signal?.addEventListener(
        'abort',
        () => {
          clearTimeout(timer);
          reject(new Error('aborted'));
        },
        { once: true },
      );
    });
  }

  private next(prefix: string): string {
    this.counter += 1;
    return `${prefix}-${this.counter}`;
  }

  private uuid(): string {
    this.counter += 1;
    return `0195c0de-0000-7000-8000-${String(this.counter).padStart(12, '0')}`;
  }

  private problem(status: number, extra: Record<string, unknown> = {}, headers: Record<string, string> = {}): Response {
    return jsonResponse(status, { title: 'Problem', status, correlationId: 'fake-correlation-id', ...extra }, headers);
  }

  private session(headers: Readonly<Record<string, string>>): { readonly session: SessionRecord; readonly steppedUp: boolean } | undefined {
    const token = headers.authorization?.replace(/^Bearer /, '');
    const access = token === undefined ? undefined : this.accessTokens.get(token);
    const session = access === undefined ? undefined : this.sessions.get(access.sessionId);
    return session === undefined || session.revoked ? undefined : { session, steppedUp: access!.steppedUp };
  }

  private tokens(session: SessionRecord) {
    const accessToken = this.next('access');
    this.accessTokens.set(accessToken, { sessionId: session.id, steppedUp: session.steppedUp });
    return {
      tokenType: 'Bearer',
      accessToken,
      expiresIn: this.accessSeconds,
      refreshToken: session.current,
      refreshTokenExpiresAt: '2027-01-23T05:00:00Z',
      sessionId: session.id,
      accountId: FAKE_ACCOUNT_ID,
      accountType: 'CUSTOMER',
    };
  }

  private challenge(phone: string) {
    const challenge: Challenge = { id: this.uuid(), phone, attempts: 0, used: false };
    this.challenges.set(challenge.id, challenge);
    const now = this.now().getTime();
    return {
      challengeId: challenge.id,
      expiresAt: new Date(now + 300_000).toISOString(),
      resendAvailableAt: new Date(now + this.resendSeconds * 1000).toISOString(),
      codeLength: FAKE_CODE.length,
    };
  }

  private handle(request: FakeRequest, query: URLSearchParams): Response {
    const { method, path, body, headers } = request;
    const input = (body ?? {}) as Record<string, unknown>;
    // Reference data (public).
    if (method === 'GET' && path === '/api/v1/markets/ET') return jsonResponse(200, testMarket);
    if (method === 'GET' && path === '/api/v1/markets/ET/cities') return jsonResponse(200, testCities);
    if (method === 'GET' && path === '/api/v1/markets/ET/catalogue/categories') return jsonResponse(200, testCategories);
    if (method === 'GET' && path === '/api/v1/markets/ET/address-schema') return jsonResponse(200, testAddressSchema);
    if (method === 'GET' && path === `/api/v1/markets/ET/cities/${testCities.items[0].id}/sub-cities`) return jsonResponse(200, testSubCities);

    // Identity.
    if (method === 'POST' && path === '/api/v1/auth/otp/challenges') {
      if ((this.wrongCodes.get(String(input.phoneNumber)) ?? 0) >= this.lockAfterWrongCodes) {
        return this.problem(429, {}, { 'Retry-After': String(this.lockSeconds) });
      }
      return jsonResponse(202, this.challenge(String(input.phoneNumber)));
    }
    if (method === 'POST' && path === '/api/v1/auth/otp/verifications') {
      const challenge = this.challenges.get(String(input.challengeId));
      if (challenge === undefined || challenge.used) return this.problem(401);
      if ((this.wrongCodes.get(challenge.phone) ?? 0) >= this.lockAfterWrongCodes) {
        return this.problem(429, {}, { 'Retry-After': String(this.lockSeconds) });
      }
      if (input.code !== FAKE_CODE) {
        const wrong = (this.wrongCodes.get(challenge.phone) ?? 0) + 1;
        this.wrongCodes.set(challenge.phone, wrong);
        return wrong >= this.lockAfterWrongCodes ? this.problem(429, {}, { 'Retry-After': String(this.lockSeconds) }) : this.problem(401);
      }
      challenge.used = true;
      // Signing in again on the same device replaces the session there.
      for (const earlier of this.sessions.values()) {
        if (earlier.deviceId === input.deviceId) {
          earlier.revoked = true;
        }
      }
      const session: SessionRecord = {
        id: this.uuid(),
        deviceId: String(input.deviceId),
        current: this.next('refresh'),
        used: new Set(),
        revoked: false,
        steppedUp: false,
      };
      this.issuedRefreshTokens.push(session.current);
      this.sessions.set(session.id, session);
      return jsonResponse(200, this.tokens(session));
    }
    if (method === 'POST' && path === '/api/v1/auth/tokens/refresh') {
      const token = String(input.refreshToken);
      const session = [...this.sessions.values()].find((item) => item.current === token || item.used.has(token));
      if (session === undefined || session.revoked) return this.problem(401);
      if (session.used.has(token) || session.deviceId !== input.deviceId) {
        // Reuse of a used token, or a token from another device: the whole session is revoked.
        session.revoked = true;
        return this.problem(401);
      }
      session.used.add(token);
      session.current = this.next('refresh');
      this.issuedRefreshTokens.push(session.current);
      const answer = this.tokens(session) as Record<string, unknown>;
      const tamper = this.tamperNextRefresh;
      this.tamperNextRefresh = undefined;
      return jsonResponse(200, tamper === undefined ? answer : tamper(answer));
    }
    if (method === 'DELETE' && path === '/api/v1/auth/sessions/current') {
      const current = this.session(headers);
      if (current === undefined) return this.problem(401);
      current.session.revoked = true;
      return jsonResponse(204, undefined);
    }
    if (method === 'POST' && path === '/api/v1/auth/step-up/challenges') {
      if (this.session(headers) === undefined) return this.problem(401);
      return jsonResponse(202, this.challenge(FAKE_PHONE));
    }
    if (method === 'POST' && path === '/api/v1/auth/step-up/verifications') {
      const current = this.session(headers);
      const challenge = this.challenges.get(String(input.challengeId));
      if (current === undefined || challenge === undefined || challenge.used || input.code !== FAKE_CODE) return this.problem(401);
      challenge.used = true;
      current.session.steppedUp = true;
      const accessToken = this.next('access');
      this.accessTokens.set(accessToken, { sessionId: current.session.id, steppedUp: true });
      return jsonResponse(200, { tokenType: 'Bearer', accessToken, expiresIn: this.accessSeconds });
    }

    // Customer account: signed-in customers only.
    if (path.startsWith('/api/v1/customer/')) {
      const current = this.session(headers);
      if (current === undefined) return this.problem(401);
      return this.customer(request, query, current.steppedUp);
    }
    const payments = this.payments?.handle(request, this.session(headers) !== undefined);
    if (payments !== undefined) return payments;
    const orders = this.orders?.handle(request, query, this.session(headers) !== undefined);
    if (orders !== undefined) return orders;
    return this.problem(404);
  }

  private profileOrDefaults(): Record<string, unknown> {
    return (
      this.profile ?? {
        id: FAKE_ACCOUNT_ID,
        marketCode: 'ET',
        phoneNumber: FAKE_PHONE,
        emailVerified: false,
        language: 'am',
        calendarDisplay: 'GREGORIAN',
        showLocalTime: true,
        createdAt: '2026-12-24T05:00:00Z',
        updatedAt: '2026-12-24T05:00:00Z',
        lockVersion: 0,
      }
    );
  }

  private address(address: Address) {
    return { ...address, coverage: { covered: true }, createdAt: '2026-12-24T05:00:00Z', updatedAt: '2026-12-24T05:00:00Z' };
  }

  private customer(request: FakeRequest, query: URLSearchParams, steppedUp: boolean): Response {
    const { method, path, headers } = request;
    const input = (request.body ?? {}) as Record<string, unknown>;
    if (path === '/api/v1/customer/profile') {
      if (method === 'GET') return jsonResponse(200, this.profileOrDefaults());
      const profile = this.profileOrDefaults();
      if (input.lockVersion !== profile.lockVersion) return this.problem(409, { type: 'urn:home-service:problem:concurrent-change' });
      if ('email' in input && this.stepUpRequiredForEmail && !steppedUp) {
        return this.problem(401, { type: 'urn:home-service:problem:step-up-required' });
      }
      const { lockVersion: _lockVersion, ...changes } = input;
      this.profile = { ...profile, ...changes, lockVersion: Number(profile.lockVersion) + 1 };
      for (const [key, value] of Object.entries(this.profile)) {
        if (value === null) delete this.profile[key];
      }
      return jsonResponse(200, this.profile);
    }
    if (path === '/api/v1/customer/addresses') {
      if (method === 'GET') {
        return jsonResponse(200, { items: [...this.addresses].sort((a, b) => Number(b.isDefault) - Number(a.isDefault)).map((item) => this.address(item)) });
      }
      const key = headers['idempotency-key'];
      const fingerprint = `${method} ${path} ${JSON.stringify(request.body)}`;
      const kept = key === undefined ? undefined : this.idempotency.get(key);
      if (kept !== undefined) {
        return kept.fingerprint === fingerprint
          ? jsonResponse(kept.status, kept.body)
          : this.problem(422, { type: 'urn:home-service:problem:idempotency-key-reused' });
      }
      const keep = (status: number, body: unknown) => {
        if (key !== undefined) this.idempotency.set(key, { fingerprint, status, body });
        return jsonResponse(status, body);
      };
      const values = (input.values ?? {}) as Record<string, string>;
      const errors = testAddressSchema.fields
        .filter((field) => field.required && (values[field.key] ?? '') === '')
        .map((field) => ({ pointer: `/values/${field.key}`, code: 'required' }));
      // A server-side rule the app does not check itself: a woreda is a number.
      if (values.woreda !== undefined && !/^[0-9]+$/.test(values.woreda)) {
        errors.push({ pointer: '/values/woreda', code: 'not_a_woreda' });
      }
      if (this.addresses.length >= this.addressLimit) {
        errors.push({ pointer: '', code: 'too_many_addresses' });
      }
      if (errors.length > 0) {
        return keep(422, { title: 'Unprocessable Content', status: 422, correlationId: 'fake-correlation-id', errors });
      }
      const isDefault = this.addresses.length === 0 || input.isDefault === true;
      if (isDefault) this.addresses.forEach((item) => ((item.isDefault = false), (item.lockVersion += 1)));
      const address: Address = { id: this.uuid(), label: String(input.label), values, isDefault, lockVersion: 0 };
      this.addresses.push(address);
      return keep(201, this.address(address));
    }
    const match = path.match(/^\/api\/v1\/customer\/addresses\/([^/]+)$/);
    const address = match === null ? undefined : this.addresses.find((item) => item.id === decodeURIComponent(match[1]));
    if (address === undefined) return this.problem(404);
    if (method === 'DELETE') {
      if (Number(query.get('lockVersion')) !== address.lockVersion) return this.problem(409, { type: 'urn:home-service:problem:concurrent-change' });
      this.addresses.splice(this.addresses.indexOf(address), 1);
      return jsonResponse(204, undefined);
    }
    if (method === 'PATCH') {
      if (input.lockVersion !== address.lockVersion) return this.problem(409, { type: 'urn:home-service:problem:concurrent-change' });
      if (typeof input.label === 'string') address.label = input.label;
      if (typeof input.values === 'object' && input.values !== null) address.values = input.values as Record<string, string>;
      if (input.isDefault === true) {
        this.addresses.forEach((item) => (item.isDefault = false));
        address.isDefault = true;
      }
      address.lockVersion += 1;
      return jsonResponse(200, this.address(address));
    }
    return jsonResponse(200, this.address(address));
  }
}
