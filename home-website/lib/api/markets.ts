import "server-only";

import type { Schema } from "@home-service/api-client";

import { callApi, type ApiConnection, type ApiResult } from "./http";

/*
 * The markets module's public reference data (contracts/openapi/modules/markets.yaml), implemented
 * by the API: the active markets, a market's cities and sub-cities and its address schema.
 */

export type Market = Schema<"Market">;
export type City = Schema<"City">;
export type SubCity = Schema<"SubCity">;
export type AddressSchema = Schema<"AddressSchema">;
export type AddressField = Schema<"AddressField">;
export type LocalizedNames = Schema<"LocalizedNames">;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function marketPath(market: string, suffix = ""): string {
  if (!/^[A-Z]{2}$/.test(market)) throw new Error("Not a market code");
  return `/api/v1/markets/${market}${suffix}`;
}

export function listMarkets(connection: ApiConnection): Promise<ApiResult<Schema<"MarketList">>> {
  return callApi(connection, { operation: "listMarkets", method: "GET", path: "/api/v1/markets", market: null });
}

export function listCities(connection: ApiConnection, market: string): Promise<ApiResult<Schema<"CityList">>> {
  return callApi(connection, { operation: "listCities", method: "GET", path: marketPath(market, "/cities"), market: null });
}

export function listSubCities(connection: ApiConnection, market: string, cityId: string): Promise<ApiResult<Schema<"SubCityList">>> {
  if (!UUID.test(cityId)) throw new Error("Not a city ID");
  return callApi(connection, { operation: "listSubCities", method: "GET", path: marketPath(market, `/cities/${cityId}/sub-cities`), market: null });
}

export function getAddressSchema(connection: ApiConnection, market: string): Promise<ApiResult<AddressSchema>> {
  return callApi(connection, { operation: "getAddressSchema", method: "GET", path: marketPath(market, "/address-schema"), market: null });
}

export { localizedName } from "./names";
