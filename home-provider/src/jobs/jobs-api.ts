// The signed-in provider's job offers and jobs (assignment.yaml, P1.K1): listMyJobOffers,
// getMyJobOffer, acceptMyJobOffer, declineMyJobOffer, listMyJobs and getMyJob. Every answer is
// sent with `Cache-Control: no-store`; the app keeps only the jobs, in its encrypted cache
// (saved-jobs.ts), never the offers. Pay comes only from these answers: the app shows it and
// never computes it (Design §7.5; JobPay).
import type { Schema } from '@home-service/api-client';

import type { AuthorizedApi } from '@/session/authorized-api';

export type MyJobOffer = Schema<'MyJobOffer'>;
export type MyJobOfferList = Schema<'MyJobOfferList'>;
export type MyJob = Schema<'MyJob'>;
export type MyJobList = Schema<'MyJobList'>;
export type JobPay = Schema<'JobPay'>;
export type JobPayLine = Schema<'JobPayLine'>;
export type CoverageZone = Schema<'CoverageZone'>;
export type JobDeclineReasonCode = Schema<'JobDeclineReasonCode'>;
export type MyJobOfferAcceptanceInput = Schema<'MyJobOfferAcceptanceInput'>;
export type MyJobOfferDeclineInput = Schema<'MyJobOfferDeclineInput'>;

/** The decline reasons, in the order the decline sheet shows them (assignment.yaml JobDeclineReasonCode). */
export const DECLINE_REASONS: readonly JobDeclineReasonCode[] = ['NOT_AVAILABLE', 'TOO_FAR', 'NOT_SUITABLE', 'PERSONAL', 'OTHER'];

/** 409 of accept and decline: the offer is no longer open, never why (assignment.yaml JobOfferConflict). */
export const JOB_OFFER_UNAVAILABLE = 'urn:home-service:problem:job-offer-unavailable';

export function listMyJobOffers(api: AuthorizedApi, signal?: AbortSignal): Promise<MyJobOfferList> {
  return api.request<MyJobOfferList>('GET', '/api/v1/provider/job-offers', { signal });
}

export function getMyJobOffer(api: AuthorizedApi, assignmentId: string, signal?: AbortSignal): Promise<MyJobOffer> {
  return api.request<MyJobOffer>('GET', '/api/v1/provider/job-offers/{assignmentId}', { pathParams: { assignmentId }, signal });
}

/**
 * Accepts with the given Idempotency-Key. The client retries a lost or failed attempt with the
 * same key (a write with a key may be repeated); the caller keeps the key for a later try only
 * after an outcome it could not see (offer-answers.ts).
 */
export function acceptMyJobOffer(
  api: AuthorizedApi,
  assignmentId: string,
  body: MyJobOfferAcceptanceInput,
  idempotencyKey: string,
): Promise<MyJob> {
  return api.request<MyJob>('POST', '/api/v1/provider/job-offers/{assignmentId}/acceptance', {
    pathParams: { assignmentId },
    body,
    idempotencyKey,
  });
}

export function declineMyJobOffer(
  api: AuthorizedApi,
  assignmentId: string,
  body: MyJobOfferDeclineInput,
  idempotencyKey: string,
): Promise<MyJobOffer> {
  return api.request<MyJobOffer>('POST', '/api/v1/provider/job-offers/{assignmentId}/decline', {
    pathParams: { assignmentId },
    body,
    idempotencyKey,
  });
}

/** The upcoming jobs, in the server's default window (today to today plus 14 days). */
export function listMyJobs(api: AuthorizedApi, signal?: AbortSignal): Promise<MyJobList> {
  return api.request<MyJobList>('GET', '/api/v1/provider/jobs', { signal });
}

export function getMyJob(api: AuthorizedApi, assignmentId: string, signal?: AbortSignal): Promise<MyJob> {
  return api.request<MyJob>('GET', '/api/v1/provider/jobs/{assignmentId}', { pathParams: { assignmentId }, signal });
}
