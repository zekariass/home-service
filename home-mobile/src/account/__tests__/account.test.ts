import { saveProblemOf } from '@/account/account-errors';
import { addressSummary } from '@/account/address-summary';
import { ApiError } from '@/api/client';
import { testAddressSchema, testSubCities } from '@/test/fake-backend';
import { testCities } from '@/test/test-services';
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
