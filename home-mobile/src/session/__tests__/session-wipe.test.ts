import type { CachedResource } from '@/cache/offline-cache';
import { SESSION_KEY } from '@/session/session-store';
import { WIPE_PENDING_KEY } from '@/session/session-wipe';
import { createTestServices } from '@/test/test-services';

const resource: CachedResource<{ readonly note: string }> = { name: 'bookingDetails', version: 1, maxAgeMs: 60_000 };

async function signedInWithCache() {
  const services = createTestServices();
  await services.sessions.startDevelopmentPlaceholder();
  await services.cache.write(resource, 'BK-0001', { note: 'fake test note' });
  return services;
}

describe('SessionWipe', () => {
  it('removes the session, the cached rows and the key, and clears both pending flags', async () => {
    const services = await signedInWithCache();

    expect(await services.sessionWipe.run()).toBe(true);

    expect(services.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(services.store.rows.size).toBe(0);
    expect(services.cipher.destroyed).toBe(1);
    expect(services.preferenceStore.values.has(WIPE_PENDING_KEY)).toBe(false);
    expect(services.secureStore.values.has(WIPE_PENDING_KEY)).toBe(false);
  });

  it('still wipes the cache when removing the session fails, and keeps the wipe pending in both places', async () => {
    const services = await signedInWithCache();
    jest.spyOn(services.secureStore, 'delete').mockRejectedValueOnce(new Error('keystore unavailable'));

    await expect(services.sessionWipe.run()).resolves.toBe(false);

    expect(services.store.rows.size).toBe(0);
    expect(services.cipher.destroyed).toBe(1);
    expect(services.preferenceStore.values.get(WIPE_PENDING_KEY)).toBe('true');
    expect(services.secureStore.values.get(WIPE_PENDING_KEY)).toBe('true');
  });

  it('still removes the session when the cache fails, and keeps the wipe pending', async () => {
    const services = await signedInWithCache();
    jest.spyOn(services.store, 'deleteAll').mockRejectedValueOnce(new Error('disk I/O error'));

    await expect(services.sessionWipe.run()).resolves.toBe(false);

    expect(services.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(services.cipher.destroyed).toBe(1);
    expect(services.preferenceStore.values.get(WIPE_PENDING_KEY)).toBe('true');
  });

  it('completePending() finishes an interrupted wipe (flag stored, app closed) on the next start', async () => {
    const services = await signedInWithCache();
    await services.preferenceStore.set(WIPE_PENDING_KEY, 'true');

    expect(await services.sessionWipe.completePending()).toBe(true);

    expect(services.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(services.store.rows.size).toBe(0);
    expect(services.preferenceStore.values.has(WIPE_PENDING_KEY)).toBe(false);
  });

  it('completePending() finds a wipe whose flag reached only secure storage (the database failed)', async () => {
    const services = await signedInWithCache();
    await services.secureStore.set(WIPE_PENDING_KEY, 'true');

    expect(await services.sessionWipe.completePending()).toBe(true);

    expect(services.secureStore.values.has(SESSION_KEY)).toBe(false);
    expect(services.store.rows.size).toBe(0);
  });

  it('completePending() fails closed when the flag cannot be read: no session may load (issue #55)', async () => {
    const services = await signedInWithCache();
    jest.spyOn(services.preferenceStore, 'get').mockRejectedValue(new Error('database is locked'));

    expect(await services.sessionWipe.completePending()).toBe(false);
    // Nothing is destroyed on a guess: the next start, with a readable flag, decides.
    expect(services.secureStore.values.has(SESSION_KEY)).toBe(true);
  });

  it('completePending() fails closed when secure storage cannot be read either', async () => {
    const services = await signedInWithCache();
    jest.spyOn(services.secureStore, 'get').mockRejectedValue(new Error('keystore unavailable'));

    expect(await services.sessionWipe.completePending()).toBe(false);
  });

  it('completePending() still runs the wipe when one copy cannot be read and the other says pending', async () => {
    const services = await signedInWithCache();
    await services.secureStore.set(WIPE_PENDING_KEY, 'true');
    jest.spyOn(services.preferenceStore, 'get').mockRejectedValue(new Error('database is locked'));

    expect(await services.sessionWipe.completePending()).toBe(true);
    expect(services.secureStore.values.has(SESSION_KEY)).toBe(false);
  });

  it('completePending() remembers a failed wipe in memory when the flag could be stored nowhere', async () => {
    const services = await signedInWithCache();
    jest.spyOn(services.preferenceStore, 'set').mockRejectedValueOnce(new Error('disk full'));
    jest.spyOn(services.secureStore, 'set').mockRejectedValueOnce(new Error('keystore unavailable'));
    jest.spyOn(services.store, 'deleteAll').mockRejectedValueOnce(new Error('disk I/O error'));
    expect(await services.sessionWipe.run()).toBe(false);

    expect(await services.sessionWipe.completePending()).toBe(true);
    expect(services.store.rows.size).toBe(0);
  });

  it('completePending() reports false while the wipe still cannot finish', async () => {
    const services = await signedInWithCache();
    await services.preferenceStore.set(WIPE_PENDING_KEY, 'true');
    jest.spyOn(services.secureStore, 'delete').mockRejectedValue(new Error('keystore unavailable'));

    expect(await services.sessionWipe.completePending()).toBe(false);
  });

  it('completePending() does nothing when no wipe is pending', async () => {
    const services = await signedInWithCache();

    expect(await services.sessionWipe.completePending()).toBe(true);

    expect(services.secureStore.values.has(SESSION_KEY)).toBe(true);
    expect(services.store.rows.size).toBe(1);
  });
});
