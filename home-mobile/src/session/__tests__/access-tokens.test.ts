// The token rules of access-tokens.ts against the fake identity backend (src/test/fake-backend.ts,
// which enforces rotation, reuse detection and device binding like the real one):
// - the access token lives in memory only, the refresh token in secure storage;
// - every refresh rotates, and the new refresh token replaces the used one;
// - "a stolen refresh token is refused after rotation": the thief's reuse revokes the session,
//   and the app's next refresh is refused, which signs the app out;
// - concurrent callers share one refresh (single-flight);
// - a refresh is sent once; a lost answer does not end the session at once, but the next
//   refresh presents the used token and is refused (no reuse grace window, follow-up);
// - a refresh that answers after sign-out is discarded: neither held nor written to storage;
// - an answer for another session or account is refused.
import { createApiClient } from '@/api/client';
import { AccessTokens, NotSignedInError, SessionRefusedError } from '@/session/access-tokens';
import { DEVICE_ID_KEY, DeviceIdentity } from '@/session/device-id';
import { MemorySecureStore } from '@/session/secure-store';
import { SESSION_KEY, SessionStore, type CustomerSession, type SessionTokens } from '@/session/session-store';
import { FAKE_CODE, FAKE_PHONE, FakeBackend } from '@/test/fake-backend';

const NOW = new Date('2026-12-24T05:00:00Z');

function setup() {
  const backend = new FakeBackend(() => NOW);
  const secureStore = new MemorySecureStore();
  const api = createApiClient({
    config: { baseUrl: 'https://api.example.test', market: 'ET' },
    fetch: backend.fetch as unknown as typeof fetch,
    sleep: async () => undefined,
  });
  const sessions = new SessionStore(secureStore, false, () => NOW);
  const device = new DeviceIdentity({ secureStore, newId: () => 'test-device-1' });
  const tokens = new AccessTokens({ api, sessions, device, now: () => NOW });
  const refused = jest.fn();
  tokens.onRefused(refused);

  /** Signs in through the fake identity backend; holds the session without an access token. */
  async function signIn(): Promise<{ session: CustomerSession; answer: SessionTokens }> {
    const challenge = await api.request<{ challengeId: string }>('POST', '/api/v1/auth/otp/challenges', {
      body: { phoneNumber: FAKE_PHONE, accountType: 'CUSTOMER' },
    });
    const answer = await api.request<SessionTokens>('POST', '/api/v1/auth/otp/verifications', {
      body: { challengeId: challenge.challengeId, code: FAKE_CODE, deviceId: (await device.get())! },
    });
    const session = await sessions.saveTokens(answer);
    tokens.begin(session);
    return { session, answer };
  }

  const refreshCalls = () => backend.requests.filter((request) => request.path === '/api/v1/auth/tokens/refresh');
  const stored = () => JSON.parse(secureStore.values.get(SESSION_KEY) ?? 'null') as CustomerSession | null;
  return { backend, secureStore, api, sessions, device, tokens, refused, signIn, refreshCalls, stored };
}

describe('AccessTokens', () => {
  it('rotates on refresh: the new refresh token replaces the used one in secure storage; the access token is never stored', async () => {
    const { signIn, tokens, stored, refreshCalls, secureStore } = setup();
    const { session } = await signIn();

    const access = await tokens.accessToken();

    expect(refreshCalls()).toHaveLength(1);
    expect(refreshCalls()[0].body).toEqual({ refreshToken: session.refreshToken, deviceId: 'test-device-1' });
    expect(stored()?.refreshToken).not.toBe(session.refreshToken);
    expect(tokens.session?.refreshToken).toBe(stored()?.refreshToken);
    expect([...secureStore.values.values()].some((value) => value.includes(access))).toBe(false);
    // Held in memory: no second refresh while it is fresh.
    expect(await tokens.accessToken()).toBe(access);
    expect(refreshCalls()).toHaveLength(1);
  });

  it('a stolen refresh token is refused after rotation, and the app is signed out', async () => {
    const { signIn, tokens, api, backend, refused, refreshCalls } = setup();
    const { session } = await signIn();
    const stolen = session.refreshToken; // copied by a thief before the app used it
    await tokens.accessToken(); // the app rotates

    // The thief presents the used token (from the thief's device, or even the same device ID).
    await expect(
      api.request('POST', '/api/v1/auth/tokens/refresh', { body: { refreshToken: stolen, deviceId: 'test-device-1' } }),
    ).rejects.toMatchObject({ kind: 'http', status: 401 });
    expect(backend.sessionRevoked()).toBe(true);

    // The app's next refresh (with its own, current token) is refused: the session is over.
    tokens.begin(tokens.session); // the next app run: no access token in memory, so it refreshes
    await expect(tokens.accessToken()).rejects.toBeInstanceOf(SessionRefusedError);
    expect(refused).toHaveBeenCalledTimes(1);
    expect(tokens.session).toBeNull();
    expect(refreshCalls()).toHaveLength(3);
  });

  it('a refresh token sent from another device revokes the session', async () => {
    const { signIn, api, backend } = setup();
    const { session } = await signIn();

    await expect(
      api.request('POST', '/api/v1/auth/tokens/refresh', { body: { refreshToken: session.refreshToken, deviceId: 'another-device-9' } }),
    ).rejects.toMatchObject({ status: 401 });
    expect(backend.sessionRevoked()).toBe(true);
  });

  it('concurrent callers share one refresh (single-flight), so the token is never presented twice', async () => {
    const { signIn, tokens, backend, refreshCalls, refused } = setup();
    await signIn();
    backend.latencyMs = 20;

    const results = await Promise.all([tokens.accessToken(), tokens.accessToken(), tokens.accessToken()]);

    expect(new Set(results).size).toBe(1);
    expect(refreshCalls()).toHaveLength(1);
    expect(backend.sessionRevoked()).toBe(false);
    expect(refused).not.toHaveBeenCalled();
  });

  it('a refresh is sent once: a lost answer keeps the session only until the next refresh, which is refused', async () => {
    const backend = new FakeBackend(() => NOW);
    const secureStore = new MemorySecureStore();
    const api = createApiClient({
      config: { baseUrl: 'https://api.example.test', market: 'ET' },
      fetch: backend.fetch as unknown as typeof fetch,
      sleep: async () => undefined,
    });
    const sessions = new SessionStore(secureStore, false, () => NOW);
    const device = new DeviceIdentity({ secureStore, newId: () => 'test-device-1' });
    const tokens = new AccessTokens({ api, sessions, device, now: () => NOW });
    const refused = jest.fn();
    tokens.onRefused(refused);
    const challenge = await api.request<{ challengeId: string }>('POST', '/api/v1/auth/otp/challenges', { body: { phoneNumber: FAKE_PHONE, accountType: 'CUSTOMER' } });
    const answer = await api.request<SessionTokens>('POST', '/api/v1/auth/otp/verifications', {
      body: { challengeId: challenge.challengeId, code: FAKE_CODE, deviceId: 'test-device-1' },
    });
    tokens.begin(await sessions.saveTokens(answer));
    backend.loseNextAnswer('POST', '/api/v1/auth/tokens/refresh');

    jest.useFakeTimers();
    try {
      const pending = tokens.accessToken();
      const outcome = pending.catch((error: unknown) => error);
      await jest.advanceTimersByTimeAsync(30_000);
      expect(await outcome).toMatchObject({ kind: 'timeout' });
    } finally {
      jest.useRealTimers();
    }
    expect(backend.requests.filter((request) => request.path === '/api/v1/auth/tokens/refresh')).toHaveLength(1);
    expect(refused).not.toHaveBeenCalled();
    expect(tokens.session).not.toBeNull();
    // The server rotated before the answer was lost: the next refresh presents the used token.
    await expect(tokens.accessToken()).rejects.toBeInstanceOf(SessionRefusedError);
    expect(refused).toHaveBeenCalledTimes(1);
    expect(tokens.session).toBeNull();
  });

  it('a refresh that answers after sign-out is discarded: its token is neither held nor saved', async () => {
    const { signIn, tokens, backend, stored, sessions, refused } = setup();
    await signIn();
    backend.latencyMs = 20;

    const pending = tokens.accessToken();
    tokens.end();
    await sessions.clear();

    await expect(pending).rejects.toBeInstanceOf(NotSignedInError);
    expect(stored()).toBeNull();
    expect(tokens.session).toBeNull();
    expect(refused).not.toHaveBeenCalled();
  });

  // P12: the answer arrives after sign-out. Nothing of it may be held or stored.
  it('a successful refresh answer held until after sign-out is neither held nor written', async () => {
    const { signIn, tokens, backend, secureStore, refused } = setup();
    await signIn();
    const writes = jest.spyOn(secureStore, 'set');
    const held = backend.holdNextAnswer('POST', '/api/v1/auth/tokens/refresh');

    const pending = tokens.accessToken().catch((error: unknown) => error);
    await held.handled; // the server rotated; its answer is on the way
    tokens.end(); // sign-out
    held.release();

    expect(await pending).toBeInstanceOf(NotSignedInError);
    expect(tokens.session).toBeNull();
    const rotated = backend.issuedRefreshTokens.at(-1)!;
    expect(writes.mock.calls.some(([, value]) => value.includes(rotated))).toBe(false);
    expect(refused).not.toHaveBeenCalled();
  });

  // P3: the refresh passed its own check, then waits in the store's queue while sign-out happens.
  it('a rotated token waiting to be saved when sign-out happens is never written', async () => {
    const { signIn, tokens, backend, secureStore, sessions } = setup();
    const { answer } = await signIn();
    const writes = jest.spyOn(secureStore, 'set');
    let openGate: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => (openGate = resolve));
    const original = MemorySecureStore.prototype.set;
    writes.mockImplementationOnce(async function (this: MemorySecureStore, key: string, value: string) {
      await gate; // an earlier write still running holds the queue
      return original.call(secureStore, key, value);
    });
    const saves = jest.spyOn(sessions, 'saveTokens');
    const earlier = sessions.saveTokens(answer);

    const pending = tokens.accessToken().catch((error: unknown) => error);
    while (saves.mock.calls.length < 2) {
      await new Promise((resolve) => setTimeout(resolve, 0)); // until the rotated token is queued
    }
    tokens.end(); // sign-out while it waits
    openGate();
    await earlier;

    expect(await pending).toBeInstanceOf(NotSignedInError);
    const rotated = backend.issuedRefreshTokens.at(-1)!;
    expect(writes.mock.calls.some(([, value]) => value.includes(rotated))).toBe(false);
  });

  // P13
  it.each([
    ['another session', { sessionId: '0195c0de-0000-7000-8000-00000000ffff' }],
    ['another account', { accountId: '0195c0de-0000-7000-8000-00000000eeee' }],
  ])('refuses a refresh answer for %s, and keeps none of it', async (_name, change) => {
    const { signIn, tokens, backend, stored, refused } = setup();
    const { session } = await signIn();
    backend.tamperNextRefresh = (answer) => ({ ...answer, ...change });

    await expect(tokens.accessToken()).rejects.toBeInstanceOf(SessionRefusedError);

    expect(refused).toHaveBeenCalledTimes(1);
    expect(tokens.session).toBeNull();
    expect(stored()?.refreshToken).toBe(session.refreshToken);
  });

  it('a step-up token is held only for the session the step-up started in', async () => {
    const { signIn, tokens } = setup();
    const { session } = await signIn();
    const generation = tokens.generationNow;
    tokens.end();
    tokens.begin(session);

    tokens.replaceAccess({ tokenType: 'Bearer', accessToken: 'stepped-up-access', expiresIn: 600 }, generation);

    expect(await tokens.accessToken()).not.toBe('stepped-up-access');
  });

  it('end() hands the server sign-out the access token held, and drops it', async () => {
    const { signIn, tokens } = setup();
    const { answer } = await signIn();
    tokens.begin(tokens.session, { accessToken: answer.accessToken, expiresIn: answer.expiresIn });

    expect(tokens.end()).toMatchObject({ accessToken: answer.accessToken });
    await expect(tokens.accessToken()).rejects.toBeInstanceOf(NotSignedInError);
  });

  it('refreshes with the device ID kept in secure storage, not the installation ID', async () => {
    const { signIn, tokens, secureStore, refreshCalls } = setup();
    await signIn();
    await tokens.accessToken();

    expect(secureStore.values.get(DEVICE_ID_KEY)).toBe('test-device-1');
    expect(refreshCalls()[0].body).toMatchObject({ deviceId: 'test-device-1' });
  });
});

describe('DeviceIdentity', () => {
  it('makes a new ID when secure storage has none (a backup restored onto another phone), and keeps it', async () => {
    const secureStore = new MemorySecureStore();
    let ids = 0;
    const device = new DeviceIdentity({ secureStore, newId: () => `test-device-${++ids}` });

    const [first, second] = await Promise.all([device.get(), device.get()]);

    expect(first).toBe('test-device-1');
    expect(second).toBe('test-device-1');
    expect(secureStore.values.get(DEVICE_ID_KEY)).toBe('test-device-1');
    expect(await new DeviceIdentity({ secureStore, newId: () => 'never-used-9' }).get()).toBe('test-device-1');
  });

  it('fails closed: no new ID when secure storage cannot be read (a locked iPhone)', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(DEVICE_ID_KEY, 'test-device-1');
    jest.spyOn(secureStore, 'get').mockRejectedValueOnce(new Error('User interaction is not allowed'));
    const newId = jest.fn(() => 'test-device-2');
    const device = new DeviceIdentity({ secureStore, newId });

    expect(await device.get()).toBeNull();
    expect(newId).not.toHaveBeenCalled();
    expect(await device.get()).toBe('test-device-1');
  });
});
