import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache } from '@/cache/offline-cache';
import { RETAIN_AFTER_JOB_MS_ILLUSTRATIVE, addressTextValues, SAVED_JOBS_KEY, SavedJobsStore, keepUntil, savedJobsResource, toSavedJob } from '@/jobs/saved-jobs';
import { fakeJobFor, fakeOffer } from '@/test/fake-backend';
import { TestCipher } from '@/test/test-services';

const ACCOUNT = '0195c0de-0000-7000-8000-0000000000c1';

function setUp(start = '2026-12-24T05:00:00Z') {
  let now = new Date(start);
  const store = new MemoryCacheStore();
  const cache = new OfflineCache({ store, cipher: new TestCipher(), now: () => now });
  cache.setAccount(ACCOUNT);
  return { store, cache, saved: new SavedJobsStore(cache, () => now), at: (time: string) => (now = new Date(time)) };
}

const job = (id: string, overrides = {}) => fakeJobFor(fakeOffer({ assignmentId: id }), overrides);

describe('toSavedJob', () => {
  it('keeps only the address values, the first name and the notes of the details', () => {
    const saved = toSavedJob(job('a'));
    expect(saved.details).toEqual({
      serviceAddress: { values: { house_number: 'Example 12', landmark: 'Example: behind the example building, blue gate' } },
      customerFirstName: 'Example',
      customerNotes: 'The gate is the green one; please ring twice.',
    });
    expect(JSON.stringify(saved)).not.toMatch(/latitude|team|allowedActions|occurrenceId/);
    // No map pin, even as the address's LOCATION value, and no city or sub-city ID (MF1 of the #80 review).
    expect(JSON.stringify(saved)).not.toContain('9.0000,38.7500');
    expect(JSON.stringify(saved)).not.toContain('000000000e10');
  });

  it('drops a pin or an ID under any key, and empty values', () => {
    expect(
      addressTextValues({ pin: '-1.2921, 36.8219', district: '0194a1b2-3c00-7d00-8e00-000000000e10', gate: ' ', landmark: 'Example: blue gate' }),
    ).toEqual({ landmark: 'Example: blue gate' });
  });

  it('keeps no details unless they are RELEASED', () => {
    expect(toSavedJob(job('a', { detailsStatus: 'WITHHELD' })).details).toBeUndefined();
    expect(toSavedJob(job('a', { detailsStatus: 'ENDED' })).details).toBeUndefined();
  });
});

describe('keepUntil', () => {
  it('is the earlier of offlineRetainUntil and the app cap after the visit ends', () => {
    const ends = Date.parse('2026-12-26T09:00:00Z');
    expect(keepUntil({ endsAt: '2026-12-26T09:00:00Z', offlineRetainUntil: '2026-12-26T10:00:00Z' })).toBe(ends + 60 * 60 * 1000);
    // A server value far in the future is capped.
    expect(keepUntil({ endsAt: '2026-12-26T09:00:00Z', offlineRetainUntil: '2027-06-01T00:00:00Z' })).toBe(ends + RETAIN_AFTER_JOB_MS_ILLUSTRATIVE);
    expect(keepUntil({ endsAt: 'not a time', offlineRetainUntil: '2026-12-26T10:00:00Z' })).toBe(Number.NEGATIVE_INFINITY);
  });
});

describe('SavedJobsStore', () => {
  it('replaces the list with the server answer: a job it no longer lists is deleted', async () => {
    const { cache, saved } = setUp();
    await saved.replace([job('a'), job('b')], cache.epoch);
    await saved.replace([job('b')], cache.epoch);

    expect((await saved.read())?.jobs.map((item) => item.assignmentId)).toEqual(['b']);
  });

  it('deletes expired jobs from storage, not only from the screen', async () => {
    const { cache, store, saved, at } = setUp();
    await saved.replace([job('a')], cache.epoch);
    expect(store.rows.size).toBe(1);

    at('2026-12-26T11:00:01Z'); // offlineRetainUntil of the fake job is 11:00
    expect((await saved.read())?.jobs ?? []).toEqual([]);
    expect(store.rows.size).toBe(0);
  });

  it('removes one job (404) and upserts one (accepted), one operation at a time', async () => {
    const { cache, saved } = setUp();
    await saved.replace([job('a'), job('b')], cache.epoch);
    await Promise.all([saved.remove('a'), saved.upsert(job('c'), cache.epoch)]);

    expect((await saved.read())?.jobs.map((item) => item.assignmentId).sort()).toEqual(['b', 'c']);
  });

  it('never saves an answer that arrives after sign-out (the cache epoch moved)', async () => {
    const { cache, store, saved } = setUp();
    const epoch = cache.epoch;
    await cache.clear();

    expect(await saved.replace([job('a')], epoch)).toBeNull();
    expect(store.rows.size).toBe(0);
  });

  it('is sealed with the account: another account reads nothing', async () => {
    const { cache, saved } = setUp();
    await saved.replace([job('a')], cache.epoch);
    cache.setAccount('0195c0de-0000-7000-8000-0000000000c2');

    expect(await cache.read(savedJobsResource, SAVED_JOBS_KEY)).toBeNull();
  });
});
