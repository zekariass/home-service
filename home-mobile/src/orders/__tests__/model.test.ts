import { ApiError } from '@/api/client';
import { NotSignedInError } from '@/session/access-tokens';

import { actionProblemOf, canConfirmCompletion, codeDigits, hasCheckInCode, isLive, visitSteps } from '../model';
import { PROBLEMS } from '../orders-api';

function http(status: number, type?: string): ApiError {
  return new ApiError('http', `HTTP ${status}`, { status, problem: type === undefined ? undefined : ({ type } as never) });
}

describe('actionProblemOf', () => {
  it('treats every 5xx, a timeout, no connection and a request in progress as an unknown outcome', () => {
    for (const status of [500, 502, 503, 504]) {
      expect(actionProblemOf(http(status))).toBe('unknownOutcome');
    }
    expect(actionProblemOf(new ApiError('timeout', 'timeout'))).toBe('unknownOutcome');
    expect(actionProblemOf(new ApiError('network', 'network'))).toBe('unknownOutcome');
    expect(actionProblemOf(new ApiError('invalid-response', 'bad'))).toBe('unknownOutcome');
    expect(actionProblemOf(http(409, PROBLEMS.inProgress))).toBe('unknownOutcome');
  });

  it('names the refusals', () => {
    expect(actionProblemOf(http(401))).toBe('sessionEnded');
    expect(actionProblemOf(new NotSignedInError())).toBe('sessionEnded');
    expect(actionProblemOf(http(403))).toBe('recipientOnly');
    expect(actionProblemOf(http(404))).toBe('notFound');
    expect(actionProblemOf(http(409, PROBLEMS.stateConflict))).toBe('stateChanged');
    expect(actionProblemOf(http(409, PROBLEMS.concurrentChange))).toBe('concurrentChange');
    expect(actionProblemOf(http(422))).toBe('invalid');
    expect(actionProblemOf(http(422, PROBLEMS.keyReused))).toBe('keyReused');
    expect(actionProblemOf(http(429))).toBe('tooManyRequests');
    expect(actionProblemOf(new Error('other'))).toBe('generic');
  });
});

describe('the visit day', () => {
  it('marks each step done, next or to come', () => {
    expect(visitSteps('SCHEDULED')?.map((step) => step.state)).toEqual(['current', 'upcoming', 'upcoming', 'upcoming', 'upcoming']);
    expect(visitSteps('EN_ROUTE')?.map((step) => step.state)).toEqual(['done', 'done', 'current', 'upcoming', 'upcoming']);
    expect(visitSteps('COMPLETED')?.every((step) => step.state === 'done')).toBe(true);
    for (const status of ['MISSED', 'NO_ACCESS', 'SKIPPED', 'RESCHEDULED', 'CANCELLED'] as const) {
      expect(visitSteps(status)).toBeNull();
    }
  });

  it('has a check-in code only while the provider is confirmed or on the way', () => {
    expect(hasCheckInCode('SCHEDULED')).toBe(false);
    expect(hasCheckInCode('PROVIDER_CONFIRMED')).toBe(true);
    expect(hasCheckInCode('EN_ROUTE')).toBe(true);
    expect(hasCheckInCode('ARRIVED')).toBe(false);
  });

  it('refreshes only a visit that can still change', () => {
    expect(isLive('IN_PROGRESS')).toBe(true);
    expect(isLive('COMPLETED')).toBe(false);
    expect(isLive('CANCELLED')).toBe(false);
  });

  it('offers the confirmation once, after completion', () => {
    expect(canConfirmCompletion({ occurrenceStatus: 'COMPLETED' })).toBe(true);
    expect(canConfirmCompletion({ occurrenceStatus: 'COMPLETED', completionConfirmedAt: '2027-01-11T10:00:00Z' })).toBe(false);
    expect(canConfirmCompletion({ occurrenceStatus: 'IN_PROGRESS' })).toBe(false);
  });

  it('splits a four-digit code into its boxes', () => {
    expect(codeDigits('4815')).toEqual(['4', '8', '1', '5']);
    expect(codeDigits('48151')).toEqual(['48151']);
  });
});
