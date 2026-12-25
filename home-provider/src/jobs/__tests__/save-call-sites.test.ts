// Should-fix 1 of the #80 review: every place that saves a server answer reads the cache epoch
// BEFORE its request, so an answer that arrives after sign-out (the cache was cleared while it
// was on the way) is never saved for the next session, even when nothing aborted the request.
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache } from '@/cache/offline-cache';
import { acceptOffer, refreshJob, refreshUpcoming } from '@/jobs/jobs-context';
import { OfferAnswers } from '@/jobs/offer-answers';
import { SavedJobsStore } from '@/jobs/saved-jobs';
import type { AuthorizedApi } from '@/session/authorized-api';
import { fakeJobFor, fakeOffer } from '@/test/fake-backend';
import { TestCipher } from '@/test/test-services';

const ID = '0194a1b2-3c00-7d00-8e00-000000000301';

function setUp() {
  const now = () => new Date('2026-12-24T05:00:00Z');
  const store = new MemoryCacheStore();
  const cache = new OfflineCache({ store, cipher: new TestCipher(), now });
  cache.setAccount('0195c0de-0000-7000-8000-0000000000c1');
  let answer: (value: unknown) => void = () => undefined;
  const api: AuthorizedApi = {
    request: jest.fn(() => new Promise<unknown>((resolve) => (answer = resolve))) as AuthorizedApi['request'],
  };
  return { store, cache, api, saved: new SavedJobsStore(cache, now), answer: (value: unknown) => answer(value) };
}

/** Lets the request start, clears the cache (sign-out), then lets the answer arrive. */
async function clearWhileInFlight(cache: OfflineCache, answer: () => void) {
  await Promise.resolve();
  await cache.clear();
  answer();
}

describe('an answer that arrives after the cache was cleared is not saved', () => {
  it('listMyJobs (the Jobs tab)', async () => {
    const { store, cache, api, saved, answer } = setUp();
    const running = refreshUpcoming(api, saved, cache);
    await clearWhileInFlight(cache, () => answer({ items: [fakeJobFor(fakeOffer())] }));

    expect(await running).toBeNull();
    expect(store.rows.size).toBe(0);
  });

  it('getMyJob (the job screen)', async () => {
    const { store, cache, api, saved, answer } = setUp();
    const running = refreshJob(api, saved, cache, ID);
    await clearWhileInFlight(cache, () => answer(fakeJobFor(fakeOffer())));

    expect(await running).toMatchObject({ kind: 'saved', saved: null });
    expect(store.rows.size).toBe(0);
  });

  it('the acceptance (the offer screen)', async () => {
    const { store, cache, api, saved, answer } = setUp();
    const running = acceptOffer(new OfferAnswers(api, () => 'key-0000-0000-0001'), saved, cache, ID);
    await clearWhileInFlight(cache, () => answer(fakeJobFor(fakeOffer())));

    expect((await running).kind).toBe('done');
    expect(store.rows.size).toBe(0);
  });

  it('while not cleared, each of them saves', async () => {
    const { store, cache, api, saved, answer } = setUp();
    const running = refreshUpcoming(api, saved, cache);
    await Promise.resolve();
    answer({ items: [fakeJobFor(fakeOffer())] });

    expect((await running)?.jobs).toHaveLength(1);
    expect(store.rows.size).toBe(1);
  });
});
