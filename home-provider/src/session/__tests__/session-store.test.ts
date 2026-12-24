import { MemorySecureStore } from '@/session/secure-store';
import { PlaceholderSignInUnavailableError, SESSION_KEY, SessionStore } from '@/session/session-store';

const now = () => new Date('2026-12-24T05:00:00Z');

describe('SessionStore', () => {
  it('starts a development placeholder session in secure storage, and loads it back', async () => {
    const secureStore = new MemorySecureStore();
    const sessions = new SessionStore(secureStore, true, now);

    const session = await sessions.startDevelopmentPlaceholder();

    expect(session).toEqual({ kind: 'development-placeholder', startedAt: '2026-12-24T05:00:00.000Z' });
    expect(secureStore.values.has(SESSION_KEY)).toBe(true);
    expect(await new SessionStore(secureStore, true, now).load()).toEqual(session);
  });

  it('refuses the placeholder in a release build', async () => {
    const sessions = new SessionStore(new MemorySecureStore(), false, now);

    expect(sessions.placeholderSignInAvailable).toBe(false);
    await expect(sessions.startDevelopmentPlaceholder()).rejects.toBeInstanceOf(PlaceholderSignInUnavailableError);
  });

  it('does not load a placeholder session in a release build, and deletes it', async () => {
    const secureStore = new MemorySecureStore();
    await new SessionStore(secureStore, true, now).startDevelopmentPlaceholder();

    expect(await new SessionStore(secureStore, false, now).load()).toBeNull();
    expect(secureStore.values.has(SESSION_KEY)).toBe(false);
  });

  it('treats an unreadable value as signed out', async () => {
    const secureStore = new MemorySecureStore();
    await secureStore.set(SESSION_KEY, 'not json');

    expect(await new SessionStore(secureStore, true, now).load()).toBeNull();
  });

  it('clear() removes the session', async () => {
    const secureStore = new MemorySecureStore();
    const sessions = new SessionStore(secureStore, true, now);
    await sessions.startDevelopmentPlaceholder();

    await sessions.clear();

    expect(await sessions.load()).toBeNull();
  });
});
