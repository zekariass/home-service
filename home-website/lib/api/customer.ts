import "server-only";

import type { Schema } from "@home-service/api-client";

import { callApi, type ApiConnection, type ApiResult } from "./http";

/*
 * The customer module's operations for the signed-in customer (contracts/openapi/modules/
 * customer.yaml, P1.W0-C). They are `x-implementation: planned`: no backend implements them yet,
 * so the website is built and tried against the contract's mock server (`npm run contract:mock`).
 * Every call sends the customer's access token and the market of their account.
 */

export type CustomerProfile = Schema<"CustomerProfile">;
export type CustomerProfileChanges = Schema<"CustomerProfileChanges">;
export type SavedAddress = Schema<"SavedAddress">;
export type SavedAddressInput = Schema<"SavedAddressInput">;
export type SavedAddressChanges = Schema<"SavedAddressChanges">;
export type DataRequest = Schema<"DataRequest">;
export type DataRequestKind = Schema<"DataRequestKind">;

export interface CustomerCaller {
  readonly connection: ApiConnection;
  readonly market: string;
  readonly accessToken: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function idPath(prefix: string, id: string, suffix = ""): string {
  if (!UUID.test(id)) throw new Error("Not an ID");
  return `${prefix}/${encodeURIComponent(id)}${suffix}`;
}

export function getMyCustomerProfile(caller: CustomerCaller): Promise<ApiResult<CustomerProfile>> {
  return callApi(caller.connection, { operation: "getMyCustomerProfile", method: "GET", path: "/api/v1/customer/profile", market: caller.market, accessToken: caller.accessToken });
}

export function updateMyCustomerProfile(caller: CustomerCaller, changes: CustomerProfileChanges): Promise<ApiResult<CustomerProfile>> {
  return callApi(caller.connection, {
    operation: "updateMyCustomerProfile",
    method: "PATCH",
    path: "/api/v1/customer/profile",
    market: caller.market,
    accessToken: caller.accessToken,
    body: changes,
  });
}

export function listMyAddresses(caller: CustomerCaller): Promise<ApiResult<Schema<"SavedAddressList">>> {
  return callApi(caller.connection, { operation: "listMyAddresses", method: "GET", path: "/api/v1/customer/addresses", market: caller.market, accessToken: caller.accessToken });
}

export function getMyAddress(caller: CustomerCaller, addressId: string): Promise<ApiResult<SavedAddress>> {
  return callApi(caller.connection, {
    operation: "getMyAddress",
    method: "GET",
    path: idPath("/api/v1/customer/addresses", addressId),
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function createMyAddress(caller: CustomerCaller, input: SavedAddressInput, idempotencyKey: string): Promise<ApiResult<SavedAddress>> {
  return callApi(caller.connection, {
    operation: "createMyAddress",
    method: "POST",
    path: "/api/v1/customer/addresses",
    market: caller.market,
    accessToken: caller.accessToken,
    body: input,
    idempotencyKey,
  });
}

export function updateMyAddress(caller: CustomerCaller, addressId: string, changes: SavedAddressChanges): Promise<ApiResult<SavedAddress>> {
  return callApi(caller.connection, {
    operation: "updateMyAddress",
    method: "PATCH",
    path: idPath("/api/v1/customer/addresses", addressId),
    market: caller.market,
    accessToken: caller.accessToken,
    body: changes,
  });
}

export function deleteMyAddress(caller: CustomerCaller, addressId: string, lockVersion: number): Promise<ApiResult<unknown>> {
  if (!Number.isSafeInteger(lockVersion) || lockVersion < 0) throw new Error("Not a lock version");
  return callApi(caller.connection, {
    operation: "deleteMyAddress",
    method: "DELETE",
    path: `${idPath("/api/v1/customer/addresses", addressId)}?lockVersion=${lockVersion}`,
    market: caller.market,
    accessToken: caller.accessToken,
  });
}

export function listMyDataRequests(caller: CustomerCaller): Promise<ApiResult<Schema<"DataRequestList">>> {
  return callApi(caller.connection, { operation: "listMyDataRequests", method: "GET", path: "/api/v1/customer/data-requests", market: caller.market, accessToken: caller.accessToken });
}

export function createMyDataRequest(caller: CustomerCaller, kind: DataRequestKind, idempotencyKey: string): Promise<ApiResult<DataRequest>> {
  return callApi(caller.connection, {
    operation: "createMyDataRequest",
    method: "POST",
    path: "/api/v1/customer/data-requests",
    market: caller.market,
    accessToken: caller.accessToken,
    body: { kind },
    idempotencyKey,
  });
}

export function cancelMyDataRequest(caller: CustomerCaller, dataRequestId: string, lockVersion: number): Promise<ApiResult<DataRequest>> {
  return callApi(caller.connection, {
    operation: "cancelMyDataRequest",
    method: "POST",
    path: idPath("/api/v1/customer/data-requests", dataRequestId, "/cancellation"),
    market: caller.market,
    accessToken: caller.accessToken,
    body: { lockVersion },
  });
}
