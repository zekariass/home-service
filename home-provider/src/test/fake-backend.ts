// A fake of the backend the provider app talks to, for tests: identity's phone sign-in with
// rotating, device-bound refresh tokens (identity.yaml; the real rules are in
// home-service-api's identity module and SessionTokensIntegrationTest) and the reference data
// (markets.yaml, catalogue.yaml), and the provider's job offers and jobs (assignment.yaml,
// P1.K1): accepting and declining with Idempotency-Keys, 409 `job-offer-unavailable` for an offer
// that is no longer open or past `respondBy` (the server's clock), 404 for a job that is not the
// provider's. Copied from the customer app's fake (home-mobile/src/test/fake-backend.ts,
// P1.M1), with provider accounts and without the customer account and the step-up.
//
// The network can be made slow (`latencyMs`); a request can fail before it reaches the server
// (`failNextRequest`); and answers can be LOST: the server handles the request, then the answer
// never arrives (`loseNextAnswer`), which is what a timeout on 3G looks like. An answer can also
// be held back until the test releases it (`holdNextAnswer`). Like the real backend
// (SessionTokensIntegrationTest), signing in again on the same device replaces the previous
// session. Idempotency-Keys follow the contract
// (fulfilment.yaml `IdempotencyKey`): the same key and body get the first final answer again,
// 4xx included (a provider action's success is re-rendered from the current state, as
// assignment.yaml OFFLINE AND RETRIES says); the same key with another body is 422
// `idempotency-key-reused`; 5xx, 429 and 409 `concurrent-change` are not kept. Every name, number and address here is fake.
import type { MyJob, MyJobOffer } from '@/jobs/jobs-api';

import { jsonResponse, referenceAnswer } from './test-services';

export const FAKE_CODE = '424242';
export const FAKE_PHONE = '+251900000012';
export const FAKE_ACCOUNT_ID = '0195c0de-0000-7000-8000-0000000000c1';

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

  private readonly challenges = new Map<string, Challenge>();
  private readonly wrongCodes = new Map<string, number>();
  private readonly sessions = new Map<string, SessionRecord>();
  /** Access token -> session ID. */
  private readonly accessTokens = new Map<string, { readonly sessionId: string }>();
  /** Idempotency-Key -> the request it was first used for, and the final answer kept for it. */
  private readonly idempotency = new Map<
    string,
    {
      readonly fingerprint: string;
      readonly status: number;
      readonly body: unknown;
      /** Provider actions keep only the outcome: a replay re-renders the current state (assignment.yaml OFFLINE AND RETRIES). */
      readonly render?: () => { readonly status: number; readonly body: unknown };
    }
  >();
  /** The provider's offers and accepted jobs, by assignment ID. */
  readonly offers = new Map<string, MyJobOffer>();
  readonly jobs = new Map<string, MyJob>();
  /** How many times each offer was really accepted or declined (not replays). */
  readonly answered = new Map<string, number>();
  private counter = 0;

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
    this.sessions.set(sessionId, { id: sessionId, deviceId, current: refreshToken, used: new Set(), revoked: false });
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

  private session(headers: Readonly<Record<string, string>>): { readonly session: SessionRecord } | undefined {
    const token = headers.authorization?.replace(/^Bearer /, '');
    const access = token === undefined ? undefined : this.accessTokens.get(token);
    const session = access === undefined ? undefined : this.sessions.get(access.sessionId);
    return session === undefined || session.revoked ? undefined : { session };
  }

  private tokens(session: SessionRecord) {
    const accessToken = this.next('access');
    this.accessTokens.set(accessToken, { sessionId: session.id });
    return {
      tokenType: 'Bearer',
      accessToken,
      expiresIn: this.accessSeconds,
      refreshToken: session.current,
      refreshTokenExpiresAt: '2027-01-23T05:00:00Z',
      sessionId: session.id,
      accountId: FAKE_ACCOUNT_ID,
      accountType: 'PROVIDER',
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
    const reference = method === 'GET' ? referenceAnswer(path) : undefined;
    if (reference !== undefined) return jsonResponse(200, reference);

    // The provider's job offers and jobs (assignment.yaml).
    if (path.startsWith('/api/v1/provider/')) {
      if (this.session(headers) === undefined) return this.problem(401);
      return this.handleJobs(request);
    }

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
    return this.problem(404);
  }

  /** Sorted-key JSON, so the same body in another key order is the same body (as the server compares it). */
  private static canonical(value: unknown): string {
    return JSON.stringify(value, (_key, item: unknown) =>
      item !== null && typeof item === 'object' && !Array.isArray(item)
        ? Object.fromEntries(Object.entries(item as Record<string, unknown>).sort(([a], [b]) => (a < b ? -1 : 1)))
        : item,
    );
  }

  /**
   * Runs a write once per Idempotency-Key (fulfilment.yaml `IdempotencyKey`): the same key, path
   * and body get the first final answer again; the same key with another body is 422.
   */
  private keyed(
    request: FakeRequest,
    handle: () => { readonly status: number; readonly body: unknown },
    render?: () => { readonly status: number; readonly body: unknown },
  ): Response {
    const key = request.headers['idempotency-key'];
    if (key === undefined || !/^[A-Za-z0-9-]{16,64}$/.test(key)) {
      return this.problem(400, { type: 'urn:home-service:problem:bad-request' });
    }
    const fingerprint = `${request.method} ${request.path} ${FakeBackend.canonical(request.body ?? null)}`;
    const kept = this.idempotency.get(key);
    if (kept !== undefined) {
      if (kept.fingerprint !== fingerprint) {
        return this.problem(422, { type: 'urn:home-service:problem:idempotency-key-reused' });
      }
      // A success is re-rendered from the current state; a refusal is answered as it was.
      const replay = kept.status < 400 && kept.render !== undefined ? kept.render() : kept;
      return replay.status >= 400 ? this.problem(replay.status, replay.body as Record<string, unknown>) : jsonResponse(replay.status, replay.body);
    }
    const answer = handle();
    if (answer.status < 500 && answer.status !== 429) {
      this.idempotency.set(key, { fingerprint, ...answer, render });
    }
    return answer.status >= 400 ? this.problem(answer.status, answer.body as Record<string, unknown>) : jsonResponse(answer.status, answer.body);
  }

  private handleJobs(request: FakeRequest): Response {
    const { method, path } = request;
    const unavailable = { status: 409, body: { type: 'urn:home-service:problem:job-offer-unavailable', detail: 'This job offer is no longer available.' } };
    if (method === 'GET' && path === '/api/v1/provider/job-offers') {
      return jsonResponse(200, { items: [...this.offers.values()].filter((offer) => offer.status === 'OPEN') });
    }
    if (method === 'GET' && path === '/api/v1/provider/jobs') {
      const items = [...this.jobs.values()].sort((a, b) => Date.parse(a.startsAt) - Date.parse(b.startsAt));
      return jsonResponse(200, { items });
    }
    const offerMatch = /^\/api\/v1\/provider\/job-offers\/([^/]+)(\/acceptance|\/decline)?$/.exec(path);
    if (offerMatch !== null) {
      const [, id = '', action] = offerMatch;
      const offer = this.offers.get(id);
      if (method === 'GET' && action === undefined) {
        return offer === undefined ? this.problem(404) : jsonResponse(200, this.offerNow(offer));
      }
      if (method === 'POST' && action !== undefined) {
        // A replay re-renders: the current job (404 once released) or the current offer.
        const render =
          action === '/acceptance'
            ? () => {
                const job = this.jobs.get(id);
                return job === undefined ? { status: 404, body: {} } : { status: 200, body: job };
              }
            : () => {
                const current = this.offers.get(id);
                return current === undefined ? { status: 404, body: {} } : { status: 200, body: this.offerNow(current) };
              };
        return this.keyed(request, () => {
          if (offer === undefined) return { status: 404, body: {} };
          const current = this.offerNow(offer);
          if (current.status !== 'OPEN') return unavailable;
          const decidedAt = this.now().toISOString();
          this.answered.set(id, (this.answered.get(id) ?? 0) + 1);
          if (action === '/acceptance') {
            this.offers.set(id, { ...offer, status: 'ACCEPTED', decidedAt, allowedActions: [] });
            const job = fakeJobFor(offer);
            this.jobs.set(id, job);
            return { status: 200, body: job };
          }
          const declined: MyJobOffer = { ...offer, status: 'DECLINED', decidedAt, allowedActions: [] };
          this.offers.set(id, declined);
          return { status: 200, body: declined };
        }, render);
      }
    }
    const jobMatch = /^\/api\/v1\/provider\/jobs\/([^/]+)$/.exec(path);
    if (method === 'GET' && jobMatch !== null) {
      const job = this.jobs.get(jobMatch[1] ?? '');
      return job === undefined ? this.problem(404) : jsonResponse(200, job);
    }
    return this.problem(404);
  }

  /** The offer as the server sees it now: past `respondBy` (server clock) it has EXPIRED. */
  private offerNow(offer: MyJobOffer): MyJobOffer {
    if (offer.status === 'OPEN' && offer.respondBy !== undefined && Date.parse(offer.respondBy) <= this.now().getTime()) {
      const expired: MyJobOffer = { ...offer, status: 'EXPIRED', decidedAt: offer.respondBy, allowedActions: [] };
      this.offers.set(offer.assignmentId, expired);
      return expired;
    }
    return offer;
  }
}

/** A fake open offer (assignment.yaml MyJobOfferOpen): illustrative pay, a fake area. */
export function fakeOffer(overrides: Partial<MyJobOffer> = {}): MyJobOffer {
  return {
    assignmentId: '0194a1b2-3c00-7d00-8e00-000000000301',
    status: 'OPEN',
    role: 'LEAD',
    teamSize: 1,
    serviceCode: 'house-cleaning',
    variantCode: 'deep',
    startsAt: '2026-12-26T05:00:00Z',
    endsAt: '2026-12-26T09:00:00Z',
    timeZone: 'Africa/Addis_Ababa',
    area: {
      id: '0194a1b2-3c00-7d00-8e00-000000000e01',
      cityId: '0194a1b2-3c00-7d00-8e00-000000000e00',
      name: 'Example Zone North (illustrative)',
      illustrative: true,
      names: [
        { language: 'en', text: 'Example Zone North' },
        { language: 'am', text: 'የምሳሌ ዞን ሰሜን' },
      ],
    },
    approximateDistanceKm: 4,
    pay: {
      // ILLUSTRATIVE. The total is not the sum of the lines on purpose: the backend computes it
      // (assignment.yaml Q9, for example a pay-book rounding), and the app shows it as sent.
      total: { amount: '1700.00', currency: 'ETB' },
      lines: [
        { type: 'HOURLY_RATE', amount: { amount: '1600.00', currency: 'ETB' }, paidMinutes: 240 },
        { type: 'ALLOWANCE', amount: { amount: '50.00', currency: 'ETB' } },
      ],
      basis: 'SCHEDULED_TIME',
      publicHoliday: false,
    },
    offeredAt: '2026-12-24T04:50:00Z',
    responseWindowOpensAt: '2026-12-24T04:50:00Z',
    respondBy: '2026-12-24T05:20:00Z',
    allowedActions: ['ACCEPT', 'DECLINE'],
    ...overrides,
  };
}

/** The accepted job for a fake offer, with released details (fake address, fake first name). */
export function fakeJobFor(offer: MyJobOffer, overrides: Partial<MyJob> = {}): MyJob {
  return {
    assignmentId: offer.assignmentId,
    occurrenceId: '0194a1b2-3c00-7d00-8e00-000000000101',
    role: offer.role,
    occurrenceStatus: 'PROVIDER_CONFIRMED',
    serviceCode: offer.serviceCode,
    variantCode: offer.variantCode,
    startsAt: offer.startsAt,
    endsAt: offer.endsAt,
    timeZone: offer.timeZone,
    area: offer.area,
    pay: offer.pay,
    detailsStatus: 'RELEASED',
    detailsAvailableFrom: '2026-12-24T05:00:00Z',
    offlineRetainUntil: new Date(Date.parse(offer.endsAt) + 2 * 60 * 60 * 1000).toISOString(),
    details: {
      serviceAddress: {
        values: {
          location: '9.0000,38.7500',
          city: '0194a1b2-3c00-7d00-8e00-000000000e00',
          sub_city: '0194a1b2-3c00-7d00-8e00-000000000e10',
          house_number: 'Example 12',
          landmark: 'Example: behind the example building, blue gate',
        },
        zoneId: offer.area.id,
      },
      location: { latitude: 9.0, longitude: 38.75 },
      customerFirstName: 'Example',
      customerNotes: 'The gate is the green one; please ring twice.',
      team: [{ assignmentId: '0194a1b2-3c00-7d00-8e00-000000000305', role: 'HELPER', firstName: 'Sample' }],
    },
    allowedActions: ['WITHDRAW'],
    ...overrides,
  };
}

