import { DEVICE_ID_KEY } from '@/session/device-id';
import { CACHE_KEY_NAME } from '@/session/secure-keys';
import { INSTALLATION_ID_KEY } from '@/session/installation';
import { SESSION_KEY } from '@/session/session-store';
import { WIPE_PENDING_KEY } from '@/session/session-wipe';
import { loadSessionAtStart, sessionsAllowed } from '@/session/session-context';
import { createTestServices } from '@/test/test-services';

/** What an earlier install left in an iOS Keychain that survived uninstalling the app. */
async function leftOverSecureStorage(services: ReturnType<typeof createTestServices>) {
  await services.secureStore.set(SESSION_KEY, JSON.stringify({ kind: 'development-placeholder', startedAt: '2026-12-01T00:00:00Z' }));
  await services.secureStore.set(CACHE_KEY_NAME, 'fake-old-cache-key');
  await services.secureStore.set(WIPE_PENDING_KEY, 'true');
}

describe('Installation (first-run marker)', () => {
  it('a fresh install wipes what an earlier install left in secure storage, then records its ID', async () => {
    const services = createTestServices({ installed: false });
    await leftOverSecureStorage(services);

    expect(await services.installation.ensure()).toBe('0b7c2d3e-0000-4000-8000-000000000002');

    expect(services.secureStore.values.size).toBe(0);
    expect(services.preferenceStore.values.get(INSTALLATION_ID_KEY)).toBe('0b7c2d3e-0000-4000-8000-000000000002');
    // The earlier install's session is not loaded.
    expect(await loadSessionAtStart(services)).toEqual({ status: 'signed-out' });
  });

  it('an existing install keeps its ID and its session', async () => {
    const services = createTestServices();
    await services.sessions.startDevelopmentPlaceholder();

    expect(await services.installation.ensure()).toBe('0b7c2d3e-0000-4000-8000-000000000001');
    expect(await loadSessionAtStart(services)).toEqual({
      status: 'signed-in',
      session: expect.objectContaining({ kind: 'development-placeholder' }),
    });
  });

  it('fails closed when the marker cannot be read: no session loads', async () => {
    const services = createTestServices();
    await services.sessions.startDevelopmentPlaceholder();
    jest.spyOn(services.preferenceStore, 'get').mockRejectedValue(new Error('database is locked'));

    expect(await services.installation.ensure()).toBeNull();
    expect(await sessionsAllowed(services)).toBe(false);
    expect(await loadSessionAtStart(services)).toEqual({ status: 'unavailable' });
  });

  it('fails closed on a fresh install whose left-over secure storage cannot be wiped, and records no marker', async () => {
    const services = createTestServices({ installed: false });
    await leftOverSecureStorage(services);
    jest.spyOn(services.secureStore, 'delete').mockRejectedValue(new Error('keystore unavailable'));

    expect(await services.installation.ensure()).toBeNull();
    expect(services.preferenceStore.values.has(INSTALLATION_ID_KEY)).toBe(false);
    expect(await loadSessionAtStart(services)).toEqual({ status: 'unavailable' });
  });

  // S1 of the PR #71 review: a device ID read before the fresh-install wipe must not outlive it.
  it('the fresh-install wipe makes the device ID held in memory go too', async () => {
    const services = createTestServices({ installed: false });
    await services.secureStore.set(DEVICE_ID_KEY, 'old-install-device');
    expect(await services.device.get()).toBe('old-install-device'); // read too early

    await services.installation.ensure();

    const id = await services.device.get();
    expect(id).not.toBe('old-install-device');
    expect(services.secureStore.values.get(DEVICE_ID_KEY)).toBe(id);
  });

  // Follow-up of PR #71: start-up, the active-app re-check and a sign-in can ask at once.
  it('is single-flight: callers at the same time share one check, and a failed check is tried again', async () => {
    const services = createTestServices({ installed: false });
    await leftOverSecureStorage(services);
    const deletes = jest.spyOn(services.secureStore, 'delete');

    const [first, second] = await Promise.all([services.installation.ensure(), services.installation.ensure()]);

    expect(first).toBe('0b7c2d3e-0000-4000-8000-000000000002');
    expect(second).toBe(first);
    // One wipe only: a second one could delete a device ID made for the first caller's sign-in.
    expect(new Set(deletes.mock.calls.map(([key]) => key)).size).toBe(deletes.mock.calls.length);

    const failing = createTestServices({ installed: false });
    const get = jest.spyOn(failing.preferenceStore, 'get').mockRejectedValueOnce(new Error('database is locked'));
    expect(await failing.installation.ensure()).toBeNull();
    expect(await failing.installation.ensure()).not.toBeNull();
    expect(get).toHaveBeenCalledTimes(2);
  });
});
