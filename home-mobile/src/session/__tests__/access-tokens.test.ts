// The token rules of access-tokens.ts against the fake identity backend (src/test/fake-backend.ts,
// which enforces rotation, reuse detection and device binding like the real one):
// - the access token lives in memory only, the refresh token in secure storage;
// - every refresh rotates, and the new refresh token replaces the used one;
// - "a stolen refresh token is refused after rotation": the thief's reuse revokes the session,
//   and the app's next refresh is refused, which signs the app out;
// - concurrent callers share one refresh (single-flight);
// - a refresh is sent once, and a lost answer does not end the session;
// - a refresh that answers after sign-out is discarded and never saved.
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

  it('a refresh is sent once: a lost answer fails the request but keeps the session', async () => {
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
