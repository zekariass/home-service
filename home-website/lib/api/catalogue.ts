import "server-only";

import type { Schema } from "@home-service/api-client";

import { callApi, type ApiConnection, type ApiResult } from "./http";

/*
 * The catalogue's public reads (contracts/openapi/modules/catalogue.yaml), implemented by the API:
 * the names of the services and variants that requests, offers and orders name only by code.
 */

export type ServiceSummary = Schema<"ServiceSummary">;
export type CatalogueService = Schema<"Service">;

/** catalogue.yaml Code. */
const CODE = /^(?=.{1,60}$)[a-z][a-z0-9]*(-[a-z0-9]+)*$/;

function marketPath(market: string, suffix: string): string {
  if (!/^[A-Z]{2}$/.test(market)) throw new Error("Not a market code");
  return `/api/v1/markets/${market}/catalogue${suffix}`;
}

export function listCatalogueServices(connection: ApiConnection, market: string): Promise<ApiResult<Schema<"ServiceSummaryList">>> {
  return callApi(connection, { operation: "listCatalogueServices", method: "GET", path: marketPath(market, "/services"), market: null });
}

export function getCatalogueService(connection: ApiConnection, market: string, serviceCode: string): Promise<ApiResult<CatalogueService>> {
  if (!CODE.test(serviceCode)) throw new Error("Not a service code");
  return callApi(connection, { operation: "getCatalogueService", method: "GET", path: marketPath(market, `/services/${serviceCode}`), market: null });
}
