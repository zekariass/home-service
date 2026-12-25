import { saveProblemOf } from '@/account/account-errors';
import { addressSummary } from '@/account/address-summary';
import { addressesResource, ME, profileResource } from '@/account/customer-account';
import { ApiError } from '@/api/client';
import { MemoryCacheStore } from '@/cache/memory-store';
import { OfflineCache, type CachedResource } from '@/cache/offline-cache';
import { testAddressSchema, testSubCities } from '@/test/fake-backend';
import { TestCipher, testCities } from '@/test/test-services';
import type { AddressSchema } from '@/markets/reference-data';

const problem = (status: number, body: Record<string, unknown>, retryAfterSeconds?: number) =>
  new ApiError('http', `answered ${status}`, { status, problem: { title: 'Problem', status, ...body }, retryAfterSeconds });

describe('saveProblemOf', () => {
  it('puts each 422 problem next to the field its pointer names', () => {
    const result = saveProblemOf(
      problem(422, {
        errors: [
          { pointer: '/values/landmark', code: 'required' },
          { pointer: '/values/sub_city', code: 'unknown_sub_city' },
          { pointer: '/label', code: 'something_new' },
        ],
      }),
    );
    expect(result.fields).toEqual({ landmark: 'errors.required', sub_city: 'errors.unknownSubCity', label: 'errors.invalid' });
    expect(result.message?.key).toBe('form.errorSummary');
  });

  it('too many addresses and a missing default are about the whole form', () => {
    expect(saveProblemOf(problem(422, { errors: [{ pointer: '', code: 'too_many_addresses' }] })).message?.key).toBe('errors.tooManyAddresses');
    expect(saveProblemOf(problem(422, { errors: [{ pointer: '/isDefault', code: 'default_required' }] })).message?.key).toBe('errors.defaultRequired');
  });

  it('conflicts, rate limits and the offline case', () => {
    expect(saveProblemOf(problem(409, { type: 'urn:home-service:problem:concurrent-change' })).message?.key).toBe('errors.conflict');
    expect(saveProblemOf(problem(409, { type: 'urn:home-service:problem:idempotency-request-in-progress' })).message?.key).toBe('errors.inProgress');
    expect(saveProblemOf(problem(429, {}, 300)).message).toEqual({ key: 'errors.tooManyChanges', minutes: 5 });
    expect(saveProblemOf(new ApiError('network', 'no response')).message?.key).toBe('errors.offline');
  });
});

describe('addressSummary', () => {
  it('names the area from the sub-city and the first detail from the schema', () => {
    const summary = addressSummary(
      { values: { city: testCities.items[0].id, sub_city: testSubCities.items[0].id, woreda: '', landmark: 'Example gate' } },
      {
        schema: testAddressSchema as AddressSchema,
        cities: testCities.items,
        subCities: testSubCities.items,
        locale: 'am',
        join: (area, detail) => `${area} | ${detail}`,
      },
    );
    expect(summary).toBe('ቦሌ | Example gate');
  });
});

// P14 and P15 of the PR #71 review: the customer's profile and addresses on the device.
describe('the profile and addresses in the offline cache', () => {
  const SEVEN_DAYS_MS = 7 * 24 * 60 * 60 * 1000; // written out: the test pins the period itself
  const profile = {
    id: '01900000-0000-7000-8000-0000000000c1',
    phoneNumber: '+251900000012',
    language: 'am',
    calendarDisplay: 'gregorian',
    showLocalTime: false,
    lockVersion: 1,
  };
  const addresses = {
    items: [
      {
        id: '01900000-0000-7000-8000-0000000000a1',
        label: 'Home',
        values: { landmark: 'Example gate' },
        coverage: { status: 'covered' },
        isDefault: true,
        lockVersion: 1,
      },
    ],
  };
  const cases: readonly [string, CachedResource<unknown>, unknown][] = [
    ['profile', profileResource as CachedResource<unknown>, profile],
    ['addresses', addressesResource as CachedResource<unknown>, addresses],
  ];

  function cacheAt(start: number) {
    let now = start;
    const cache = new OfflineCache({ store: new MemoryCacheStore(), cipher: new TestCipher(), now: () => new Date(now) });
    return { cache, later: (ms: number) => (now = start + ms) };
  }

  it.each(cases)('the %s are sealed to the account: unreadable as another account', async (_name, resource, value) => {
    const { cache } = cacheAt(0);
    cache.setAccount('account-a');
    expect(await cache.write(resource, ME, value)).toBe(true);
    expect((await cache.read(resource, ME))?.value).toEqual(value);

    cache.setAccount('account-b');
    expect(await cache.read(resource, ME)).toBeNull();
    cache.setAccount(null);
    expect(await cache.read(resource, ME)).toBeNull();
  });

  it.each(cases)('the %s are not shown once they are older than 7 days', async (_name, resource, value) => {
    const { cache, later } = cacheAt(1_000_000);
    cache.setAccount('account-a');
    await cache.write(resource, ME, value);

    later(SEVEN_DAYS_MS);
    expect((await cache.read(resource, ME))?.value).toEqual(value);
    later(SEVEN_DAYS_MS + 1);
    expect(await cache.read(resource, ME)).toBeNull();
  });
});
