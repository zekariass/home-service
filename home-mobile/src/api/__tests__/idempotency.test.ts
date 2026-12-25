// M1 of the PR #71 review: an Idempotency-Key belongs to one body. The address form's routes
// prove the same with the fake backend (src/app/__tests__/account.test.tsx).
import { ApiError } from '@/api/client';
import { attemptFor, outcomeUnknown } from '@/api/idempotency';

const http = (status: number, type?: string) =>
  new ApiError('http', `answered ${status}`, { status, problem: { title: 'Problem', status, ...(type === undefined ? {} : { type }) } });

describe('attemptFor', () => {
  let next = 0;
  const newId = () => `key-${++next}`;

  it('reuses the key only for the same body', () => {
    const first = attemptFor(undefined, { label: 'Home', values: { woreda: '03' } }, newId);
    expect(attemptFor(first, { label: 'Home', values: { woreda: '03' } }, newId)).toBe(first);

    const edited = attemptFor(first, { label: 'Home', values: { woreda: '04' } }, newId);
    expect(edited.key).not.toBe(first.key);
    expect(edited.body).toBe(JSON.stringify({ label: 'Home', values: { woreda: '04' } }));
  });
});

describe('outcomeUnknown', () => {
  it('is true when the write may have been done: no answer, a timeout, a 5xx, or still in progress', () => {
    expect(outcomeUnknown(new ApiError('network', 'no answer'))).toBe(true);
    expect(outcomeUnknown(new ApiError('timeout', 'timed out'))).toBe(true);
    expect(outcomeUnknown(new ApiError('invalid-response', 'not JSON', { status: 200 }))).toBe(true);
    expect(outcomeUnknown(http(503))).toBe(true);
    expect(outcomeUnknown(http(409, 'urn:home-service:problem:idempotency-request-in-progress'))).toBe(true);
  });

  it('is false after a final 4xx, and for anything that is not an API error', () => {
    expect(outcomeUnknown(http(422))).toBe(false);
    expect(outcomeUnknown(http(422, 'urn:home-service:problem:idempotency-key-reused'))).toBe(false);
    expect(outcomeUnknown(http(409, 'urn:home-service:problem:concurrent-change'))).toBe(false);
    expect(outcomeUnknown(http(429))).toBe(false);
    expect(outcomeUnknown(new Error('bug'))).toBe(false);
  });
});
