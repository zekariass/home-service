import { MemorySecureStore } from '@/session/secure-store';
import {
  NotAProviderSessionError,
  PlaceholderSignInUnavailableError,
  SESSION_KEY,
  SessionEndedError,
  SessionStore,
  type SessionTokens,
} from '@/session/session-store';

const now = () => new Date('2026-12-24T05:00:00Z');

/** Obviously fake tokens in the shape of identity.yaml's SessionTokens. */
const tokens: SessionTokens = {
  tokenType: 'Bearer',
  accessToken: 'fake-access-token-not-a-jwt',
  expiresIn: 600,
  refreshToken: 'hsrt_fake-refresh-token',
  refreshTokenExpiresAt: '2027-01-23T09:00:00Z',
  sessionId: '01941f6c-8a00-7b2c-8d3e-1a2b3c4d5e6f',
  accountId: '01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f',
  accountType: 'PROVIDER',
};

describe('SessionStore', () => {
  it('keeps the refresh token in secure storage, never the access token, and loads it back', async () => {
    const secureStore = new MemorySecureStore();
    const sessions = new SessionStore(secureStore, false, now);

    const session = await sessions.saveTokens(tokens);

    expect(session).toEqual({
      kind: 'provider',
      refreshToken: 'hsrt_fake-refresh-token',
      refreshTokenExpiresAt: '2027-01-23T09:00:00Z',
      sessionId: tokens.sessionId,
      accountId: tokens.accountId,
    });
    const stored = secureStore.values.get(SESSION_KEY) ?? '';
    expect(stored).toContain('hsrt_fake-refresh-token');
    expect(stored).not.toContain('fake-access-token');
    // A release build loads a real session.
    expect(await new SessionStore(secureStore, false, now).load()).toEqual(session);
  });

  it('refuses tokens of an account that is not a provider, and stores nothing', async () => {
    const secureStore = new MemorySecureStore();

    await expect(new SessionStore(secureStore, false, now).saveTokens({ ...tokens, accountType: 'CUSTOMER' })).rejects.toBeInstanceOf(
      NotAProviderSessionError,
    );
    expect(secureStore.values.size).toBe(0);
  });

  it('does not load a session whose refresh token has expired, and deletes it', async () => {
    const secureStore = new MemorySecureStore();
    await new SessionStore(secureStore, false, now).saveTokens({ ...tokens, refreshTokenExpiresAt: '2026-12-24T04:59:59Z' });

    expect(await new SessionStore(secureStore, false, now).load()).toBeNull();
    expect(secureStore.values.has(SESSION_KEY)).toBe(false);
  });

  it('does not load a stored provider session that lacks its refresh token', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(SESSION_KEY, JSON.stringify({ kind: 'provider', refreshTokenExpiresAt: '2027-01-23T09:00:00Z', sessionId: 's', accountId: 'a' }));

    expect(await new SessionStore(secureStore, false, now).load()).toBeNull();
    expect(secureStore.values.has(SESSION_KEY)).toBe(false);
  });

  it('starts a development placeholder session, and loads it back in a development build', async () => {
    const secureStore = new MemorySecureStore();
    const sessions = new SessionStore(secureStore, true, now);

    const session = await sessions.startDevelopmentPlaceholder();

    expect(session).toEqual({ kind: 'development-placeholder', startedAt: '2026-12-24T05:00:00.000Z' });
    expect(await new SessionStore(secureStore, true, now).load()).toEqual(session);
  });

  it('refuses the placeholder in a release build, and does not load one that reached it', async () => {
    const secureStore = new MemorySecureStore();
    await new SessionStore(secureStore, true, now).startDevelopmentPlaceholder();
    const release = new SessionStore(secureStore, false, now);

    expect(release.placeholderSignInAvailable).toBe(false);
    await expect(release.startDevelopmentPlaceholder()).rejects.toBeInstanceOf(PlaceholderSignInUnavailableError);
    expect(await release.load()).toBeNull();
    expect(secureStore.values.has(SESSION_KEY)).toBe(false);
  });

  it('treats an unreadable value as signed out', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(SESSION_KEY, 'not json');

    expect(await new SessionStore(secureStore, true, now).load()).toBeNull();
  });

  it('rejects when secure storage cannot be read, so the caller starts signed out', async () => {
    const secureStore = new MemorySecureStore();
    jest.spyOn(secureStore, 'get').mockRejectedValueOnce(new Error('keystore unavailable'));

    await expect(new SessionStore(secureStore, false, now).load()).rejects.toThrow('keystore unavailable');
  });

  it('clear() removes the session', async () => {
    const secureStore = new MemorySecureStore();
    const sessions = new SessionStore(secureStore, false, now);
    await sessions.saveTokens(tokens);

    await sessions.clear();

    expect(await sessions.load()).toBeNull();
  });

  // A refresh's save and sign-out's clear never interleave (access-tokens.ts): a rotated token
  // that answers after sign-out started is never written back.
  it('writes and clears in order, and refuses a save whose session ended meanwhile', async () => {
    const secureStore = new MemorySecureStore();
    const sessions = new SessionStore(secureStore, false, now);
    await sessions.saveTokens(tokens);
    let current = true;

    const clearing = sessions.clear();
    current = false; // sign-out ended the session before the refresh's answer arrived
    const saving = sessions.saveTokens({ ...tokens, refreshToken: 'hsrt_fake-rotated' }, { stillCurrent: () => current });

    await clearing;
    await expect(saving).rejects.toBeInstanceOf(SessionEndedError);
    expect(secureStore.values.has(SESSION_KEY)).toBe(false);
  });
});
