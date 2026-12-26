import { ApiError } from '@/api/client';
import type { AuthorizedApi } from '@/session/authorized-api';

import { characterCount, checkFeedback, FEEDBACK_MAX_LENGTH, ratingInput, RatingSender } from '../rating';

const VISIT = '0195c0de-0000-7000-8000-0000000003a1';

describe('feedback', () => {
  it('is counted in characters, not UTF-16 units', () => {
    expect(characterCount('😀😀')).toBe(2);
    expect(checkFeedback('😀'.repeat(FEEDBACK_MAX_LENGTH))).toEqual({ ok: true, value: '😀'.repeat(FEEDBACK_MAX_LENGTH) });
    expect(checkFeedback('😀'.repeat(FEEDBACK_MAX_LENGTH + 1))).toEqual({ ok: false, problem: 'tooLong' });
  });

  it('is trimmed, left out when empty, and refused with a NUL', () => {
    expect(checkFeedback('  fine  ')).toEqual({ ok: true, value: 'fine' });
    expect(checkFeedback('   ')).toEqual({ ok: true, value: undefined });
    expect(checkFeedback('a\u0000b')).toEqual({ ok: false, problem: 'invalid' });
  });
});

describe('ratingInput', () => {
  it('sends only the aspects the visit asks about, each once', () => {
    expect(ratingInput(5, { quality: 4, other: 3, punctuality: 9 }, ['punctuality', 'quality', 'quality'], undefined)).toEqual({ overall: 5, aspects: [{ code: 'quality', score: 4 }] });
    expect(ratingInput(3, {}, [], 'ok')).toEqual({ overall: 3, feedback: 'ok' });
  });
});

describe('RatingSender', () => {
  function apiAnswering(...answers: (() => unknown)[]) {
    const keys: string[] = [];
    const api = {
      request: jest.fn(async (_method: string, _path: string, options: { idempotencyKey?: string }) => {
        keys.push(options.idempotencyKey!);
        const next = answers.shift()!;
        return next();
      }),
    } as unknown as AuthorizedApi;
    let id = 0;
    return { api, keys, sender: new RatingSender(api, () => `key-0000-0000-000${++id}`) };
  }
  const rated = () => ({ id: 'r', occurrenceId: VISIT, overall: 5, aspects: [], submittedAt: '2027-01-11T10:00:00Z' });

  it('keeps the key after a lost answer and sends the same body with it', async () => {
    const { keys, sender } = apiAnswering(() => {
      throw new ApiError('timeout', 'timeout');
    }, rated);
    expect((await sender.send(VISIT, { overall: 5 })).kind).toBe('failed');
    expect(sender.hasPending(VISIT)).toBe(true);
    expect((await sender.send(VISIT, { overall: 5 })).kind).toBe('rated');
    expect(keys[1]).toBe(keys[0]);
    expect(sender.hasPending(VISIT)).toBe(false);
  });

  it('gets a new key after a refusal', async () => {
    const { keys, sender } = apiAnswering(() => {
      throw new ApiError('http', 'HTTP 422', { status: 422 });
    }, rated);
    const refused = await sender.send(VISIT, { overall: 5 });
    expect(refused).toMatchObject({ kind: 'failed', problem: 'invalid' });
    await sender.send(VISIT, { overall: 5 });
    expect(keys[1]).not.toBe(keys[0]);
  });

  it('sends one request for two taps', async () => {
    const { api, sender } = apiAnswering(rated);
    const [first, second] = await Promise.all([sender.send(VISIT, { overall: 5 }), sender.send(VISIT, { overall: 5 })]);
    expect(first).toBe(second);
    expect(api.request).toHaveBeenCalledTimes(1);
  });
});
