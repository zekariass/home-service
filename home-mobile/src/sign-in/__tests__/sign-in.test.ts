import { ApiError } from '@/api/client';
import { MASK, callingCodeOf, maskPhone, toE164 } from '@/sign-in/phone';
import { codeRequestProblem, verificationProblem } from '@/sign-in/sign-in-api';

const http = (status: number, retryAfterSeconds?: number) => new ApiError('http', `answered ${status}`, { status, retryAfterSeconds, correlationId: 'fake-ref' });

describe('phone numbers', () => {
  it('makes E.164 from what the customer types in the market', () => {
    expect(callingCodeOf('ET')).toBe('251');
    expect(toE164('0900 000 012', '251')).toBe('+251900000012');
    expect(toE164('900-000-012', '251')).toBe('+251900000012');
    expect(toE164('+251900000012', '251')).toBe('+251900000012');
    expect(toE164('00251900000012', '251')).toBe('+251900000012');
    expect(toE164('12ab', '251')).toBeUndefined();
    expect(toE164('12', '251')).toBeUndefined();
  });

  it('masks all but the last three digits, keeping the country code', () => {
    expect(maskPhone('+251900000012')).toBe(`+251 ${MASK.repeat(3)} ${MASK.repeat(3)} 012`);
    expect(maskPhone('+256700000012')).toBe(`+256 ${MASK.repeat(3)} ${MASK.repeat(3)} 012`);
    expect(maskPhone('+251900000012')).not.toContain('900000');
  });
});

describe('sign-in problems', () => {
  it('a 429 when asking for a code says how long to wait, in whole minutes', () => {
    expect(codeRequestProblem(http(429, 61))).toEqual({ kind: 'wait', key: 'errors.tooManyCodes', minutes: 2 });
    expect(codeRequestProblem(http(429))).toEqual({ kind: 'message', key: 'errors.tooManyCodesLater' });
    expect(codeRequestProblem(http(400))).toMatchObject({ key: 'errors.phoneRejected' });
    expect(codeRequestProblem(http(503))).toMatchObject({ key: 'errors.unavailable', reference: 'fake-ref' });
    expect(codeRequestProblem(new ApiError('timeout', 'timed out'))).toMatchObject({ key: 'errors.timeout' });
    expect(codeRequestProblem(new ApiError('network', 'no response'))).toMatchObject({ key: 'errors.offline' });
  });

  it('a 429 when verifying pauses sign-in; a 401 is a wrong code', () => {
    expect(verificationProblem(http(429, 900))).toEqual({ kind: 'locked', minutes: 15 });
    expect(verificationProblem(http(429))).toEqual({ kind: 'locked', minutes: undefined });
    expect(verificationProblem(http(401))).toEqual({ kind: 'message', key: 'errors.codeWrong' });
  });
});
