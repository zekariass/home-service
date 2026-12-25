import "server-only";

import type { Schema } from "@home-service/api-client";

import { PAGE_SIZE } from "./booking";
import type { CustomerCaller } from "./customer";
import { callApi, type ApiResult } from "./http";
import { idPath, queryOf } from "./ids";

/*
 * The scheduling module's reads of the signed-in customer's agreements: their one-time orders and
 * recurring plans (contracts/openapi/modules/scheduling.yaml). `x-implementation: planned`: built
 * against the contract and its mock server until a backend task implements them. The service
 * location is personal data, never logged.
 */

export type CustomerAgreement = Schema<"CustomerAgreement">;
export type CustomerAgreementSummary = Schema<"CustomerAgreementSummary">;
export type AgreementStatus = Schema<"SchedulingAgreementStatus">;
export type AgreementKind = Schema<"SchedulingAgreementKind">;

export function listMyAgreements(caller: CustomerCaller, cursor: string | null): Promise<ApiResult<Schema<"CustomerAgreementPage">>> {
  return callApi(caller.connection, {
    operation: "listMyAgreements",
    method: "GET",
    path: `/api/v1/agreements${queryOf({ limit: String(PAGE_SIZE), cursor })}`,
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function getMyAgreement(caller: CustomerCaller, agreementId: string): Promise<ApiResult<CustomerAgreement>> {
  return callApi(caller.connection, { operation: "getMyAgreement", method: "GET", path: idPath("/api/v1/agreements", agreementId), market: caller.market, accessToken: caller.accessToken });
}
