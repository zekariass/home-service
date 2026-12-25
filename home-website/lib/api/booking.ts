import "server-only";

import type { Schema } from "@home-service/api-client";

import type { CustomerCaller } from "./customer";
import { callApi, type ApiResult } from "./http";
import { idPath, queryOf } from "./ids";

/*
 * The booking module's operations for the signed-in customer (contracts/openapi/modules/
 * booking.yaml), implemented by P1.A1: their requests and the offers they were sent. Creating,
 * changing and submitting a request (the dynamic service form) are P1.A3's. Answers, notes and
 * addresses are personal data: never logged (lib/api/http.ts logs only the operation and status).
 */

export type CustomerRequest = Schema<"CustomerRequest">;
export type CustomerRequestSummary = Schema<"CustomerRequestSummary">;
export type CustomerRequestPage = Schema<"CustomerRequestPage">;
export type RequestStatus = Schema<"RequestStatus">;
export type CustomerOffer = Schema<"CustomerOffer">;
export type CustomerOfferVersion = Schema<"CustomerOfferVersion">;
export type OfferStatus = Schema<"OfferStatus">;
export type OfferAcceptance = Schema<"OfferAcceptance">;
export type OfferPriceLine = Schema<"OfferPriceLine">;
export type Schedule = Schema<"Schedule">;

export { BOOKING_PROBLEMS } from "./booking-problems";

/** The most items one page of a list asks for (booking.yaml Limit allows 1 to 100). */
export const PAGE_SIZE = 20;

export function listMyRequests(caller: CustomerCaller, cursor: string | null): Promise<ApiResult<CustomerRequestPage>> {
  return callApi(caller.connection, {
    operation: "listMyRequests",
    method: "GET",
    path: `/api/v1/requests${queryOf({ limit: String(PAGE_SIZE), cursor })}`,
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyRequest(caller: CustomerCaller, requestId: string): Promise<ApiResult<CustomerRequest>> {
  return callApi(caller.connection, { operation: "getMyRequest", method: "GET", path: idPath("/api/v1/requests", requestId), market: caller.market, accessToken: caller.accessToken });
}

export function withdrawMyRequest(caller: CustomerCaller, requestId: string, lockVersion: number, reason: string | null): Promise<ApiResult<CustomerRequest>> {
  return callApi(caller.connection, {
    operation: "withdrawMyRequest",
    method: "POST",
    path: idPath("/api/v1/requests", requestId, "/withdrawal"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: reason === null ? { lockVersion } : { lockVersion, reason },
  });
}

export function respondToClarification(caller: CustomerCaller, requestId: string, lockVersion: number, message: string): Promise<ApiResult<CustomerRequest>> {
  return callApi(caller.connection, {
    operation: "respondToClarification",
    method: "POST",
    path: idPath("/api/v1/requests", requestId, "/clarification-response"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: { lockVersion, message },
  });
}

export function listMyRequestOffers(caller: CustomerCaller, requestId: string): Promise<ApiResult<Schema<"CustomerOfferList">>> {
  return callApi(caller.connection, {
    operation: "listMyRequestOffers",
    method: "GET",
    path: idPath("/api/v1/requests", requestId, "/offers"),
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyOffer(caller: CustomerCaller, offerId: string): Promise<ApiResult<CustomerOffer>> {
  return callApi(caller.connection, { operation: "getMyOffer", method: "GET", path: idPath("/api/v1/offers", offerId), market: caller.market, accessToken: caller.accessToken });
}

/**
 * Accepts one version. Naturally idempotent on (offer, version): repeating it answers 200 with the
 * same agreement and invoice (booking.yaml acceptOffer), so a retry after a lost answer is safe and
 * no Idempotency-Key is sent.
 */
export function acceptOffer(caller: CustomerCaller, offerId: string, offerVersion: number): Promise<ApiResult<OfferAcceptance>> {
  return callApi(caller.connection, {
    operation: "acceptOffer",
    method: "POST",
    path: idPath("/api/v1/offers", offerId, "/acceptance"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: { offerVersion },
  });
}

export function rejectOffer(caller: CustomerCaller, offerId: string, offerVersion: number, reason: string | null): Promise<ApiResult<CustomerOffer>> {
  return callApi(caller.connection, {
    operation: "rejectOffer",
    method: "POST",
    path: idPath("/api/v1/offers", offerId, "/rejection"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: reason === null ? { offerVersion } : { offerVersion, reason },
  });
}
