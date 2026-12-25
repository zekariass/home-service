import { ApiError } from '@/api/client';
import { OfferAnswers } from '@/jobs/offer-answers';
import type { AuthorizedApi } from '@/session/authorized-api';
import { fakeJobFor, fakeOffer } from '@/test/fake-backend';

const ID = '0194a1b2-3c00-7d00-8e00-000000000301';
const problem = (status: number, type?: string) =>
  new ApiError('http', `answered ${status}`, { status, problem: { title: 'Problem', status, ...(type === undefined ? {} : { type }) } });

function setUp(answers: ((path: string, options: { body?: unknown; idempotencyKey?: string }) => unknown)[]) {
  const calls: { path: string; body?: unknown; key?: string }[] = [];
  const api: AuthorizedApi = {
    request: jest.fn(async (_method, path, options = {}) => {
      calls.push({ path, body: options.body, key: options.idempotencyKey });
      const next = answers.shift();
      if (next === undefined) throw new Error('no answer left');
      return next(path, options);
    }) as AuthorizedApi['request'],
  };
  let ids = 0;
  return { calls, answers: new OfferAnswers(api, () => `key-0000-0000-000${++ids}`) };
}

const fail = (error: unknown) => () => {
  throw error;
};

describe('OfferAnswers', () => {
  it('keeps the key after an unseen outcome and sends the same key and body again', async () => {
    const { calls, answers } = setUp([fail(new ApiError('timeout', 'timed out')), () => fakeJobFor(fakeOffer())]);

    expect((await answers.accept(ID)).kind).toBe('unknown');
    expect(answers.hasPending('accept', ID)).toBe(true);
    expect((await answers.accept(ID)).kind).toBe('done');

    expect(calls.map((call) => call.key)).toEqual(['key-0000-0000-0001', 'key-0000-0000-0001']);
    expect(calls.map((call) => call.body)).toEqual([{}, {}]);
    expect(answers.hasPending('accept', ID)).toBe(false);
  });

  it('a decline with another reason after an unseen outcome gets a new key', async () => {
    const { calls, answers } = setUp([fail(problem(503)), () => fakeOffer({ status: 'DECLINED' })]);

    await answers.decline(ID, 'TOO_FAR');
    await answers.decline(ID, 'PERSONAL');

    expect(calls.map((call) => call.key)).toEqual(['key-0000-0000-0001', 'key-0000-0000-0002']);
    expect(calls.map((call) => call.body)).toEqual([{ reasonCode: 'TOO_FAR' }, { reasonCode: 'PERSONAL' }]);
  });

  it('409 job-offer-unavailable: drops the key and reads the offer again to say what became of it', async () => {
    const { calls, answers } = setUp([
      fail(problem(409, 'urn:home-service:problem:job-offer-unavailable')),
      () => fakeOffer({ status: 'EXPIRED', allowedActions: [] }),
    ]);

    const outcome = await answers.accept(ID);

    expect(outcome).toEqual({ kind: 'unavailable', offer: expect.objectContaining({ status: 'EXPIRED' }) });
    expect(calls[1]?.path).toBe('/api/v1/provider/job-offers/{assignmentId}');
    expect(answers.hasPending('accept', ID)).toBe(false);
  });

  it('409 request in progress is an unseen outcome: the key is kept', async () => {
    const { answers } = setUp([fail(problem(409, 'urn:home-service:problem:idempotency-request-in-progress'))]);

    expect((await answers.accept(ID)).kind).toBe('unknown');
    expect(answers.hasPending('accept', ID)).toBe(true);
  });

  it('is single-flight: two taps at once send one request with one key and get the same outcome (#80 review)', async () => {
    const { calls, answers } = setUp([() => fakeJobFor(fakeOffer())]);

    const [first, second] = await Promise.all([answers.accept(ID), answers.accept(ID)]);

    expect(calls).toHaveLength(1);
    expect(first).toBe(second);
    expect(first.kind).toBe('done');
    // Once it is over, a new tap sends again.
    const { calls: later, answers: again } = setUp([fail(new ApiError('network', 'no answer')), () => fakeJobFor(fakeOffer())]);
    await again.accept(ID);
    await again.accept(ID);
    expect(later).toHaveLength(2);
  });

  it('404 is gone, and any other final answer fails; neither keeps the key', async () => {
    const { answers } = setUp([fail(problem(404)), fail(problem(422, 'urn:home-service:problem:idempotency-key-reused'))]);

    expect((await answers.accept(ID)).kind).toBe('gone');
    expect((await answers.accept(ID)).kind).toBe('failed');
    expect(answers.hasPending('accept', ID)).toBe(false);
  });
});
