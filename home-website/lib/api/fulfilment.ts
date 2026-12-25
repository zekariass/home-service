import "server-only";

import type { Schema } from "@home-service/api-client";

import { PAGE_SIZE } from "./booking";
import type { CustomerCaller } from "./customer";
import { callApi, type ApiResult } from "./http";
import { idPath, queryOf } from "./ids";

/*
 * The fulfilment module's operations for the signed-in customer: their visits, the check-in code,
 * the completion report and confirmation, and the rating (contracts/openapi/modules/fulfilment.yaml).
 * `x-implementation: planned`: built against the contract and its mock server until P1.E1.
 *
 * The check-in code is a secret for the recipient customer only: it is read on the website's server,
 * rendered into a page that is never stored by a cache (no-store), and never logged or kept.
 * Photo URLs are short-lived signed URLs: never logged either.
 */

export type CustomerVisit = Schema<"CustomerVisit">;
export type CustomerVisitSummary = Schema<"CustomerVisitSummary">;
export type OccurrenceStatus = Schema<"OccurrenceStatus">;
export type CustomerCheckInCode = Schema<"CustomerCheckInCode">;
export type CustomerVisitCompletion = Schema<"CustomerVisitCompletion">;
export type CustomerRating = Schema<"CustomerRating">;
export type CustomerRatingInput = Schema<"CustomerRatingInput">;
export type VisitPeriod = "UPCOMING" | "PAST";

export const FULFILMENT_PROBLEMS = {
  stateConflict: "urn:home-service:problem:fulfilment-state-conflict",
} as const;

export function listMyVisits(
  caller: CustomerCaller,
  options: { readonly period: VisitPeriod; readonly agreementId?: string | null; readonly cursor?: string | null; readonly limit?: number },
): Promise<ApiResult<Schema<"CustomerVisitPage">>> {
  const limit = options.limit ?? PAGE_SIZE;
  if (!Number.isInteger(limit) || limit < 1 || limit > 100) throw new Error("Not a page size");
  const agreementId = options.agreementId ?? null;
  // The agreement ID is a path-safe UUID or nothing (idPath checks it).
  if (agreementId !== null) idPath("", agreementId);
  return callApi(caller.connection, {
    operation: "listMyVisits",
    method: "GET",
    path: `/api/v1/visits${queryOf({ period: options.period, agreementId, limit: String(limit), cursor: options.cursor ?? null })}`,
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyVisit(caller: CustomerCaller, occurrenceId: string): Promise<ApiResult<CustomerVisit>> {
  return callApi(caller.connection, { operation: "getMyVisit", method: "GET", path: idPath("/api/v1/visits", occurrenceId), market: caller.market, accessToken: caller.accessToken });
}

export function getMyCheckInCode(caller: CustomerCaller, occurrenceId: string): Promise<ApiResult<CustomerCheckInCode>> {
  return callApi(caller.connection, {
    operation: "getMyCheckInCode",
    method: "GET",
    path: idPath("/api/v1/visits", occurrenceId, "/check-in-code"),
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyVisitCompletion(caller: CustomerCaller, occurrenceId: string): Promise<ApiResult<CustomerVisitCompletion>> {
  return callApi(caller.connection, {
    operation: "getMyVisitCompletion",
    method: "GET",
    path: idPath("/api/v1/visits", occurrenceId, "/completion"),
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

/** Records the customer's confirmation; confirming again returns the visit unchanged (fulfilment.yaml). */
export function confirmMyVisitCompletion(caller: CustomerCaller, occurrenceId: string): Promise<ApiResult<CustomerVisit>> {
  return callApi(caller.connection, {
    operation: "confirmMyVisitCompletion",
    method: "POST",
    path: idPath("/api/v1/visits", occurrenceId, "/completion-confirmation"),
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyVisitRating(caller: CustomerCaller, occurrenceId: string): Promise<ApiResult<CustomerRating>> {
  return callApi(caller.connection, { operation: "getMyVisitRating", method: "GET", path: idPath("/api/v1/visits", occurrenceId, "/rating"), market: caller.market, accessToken: caller.accessToken });
}

/** Rates a visit once. The Idempotency-Key makes a retry of the same rating return the first answer. */
export function createMyVisitRating(caller: CustomerCaller, occurrenceId: string, input: CustomerRatingInput, idempotencyKey: string): Promise<ApiResult<CustomerRating>> {
  return callApi(caller.connection, {
    operation: "createMyVisitRating",
    method: "POST",
    path: idPath("/api/v1/visits", occurrenceId, "/rating"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: input,
    idempotencyKey,
  });
}
