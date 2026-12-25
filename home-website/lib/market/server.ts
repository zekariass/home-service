import "server-only";

import { cacheLife } from "next/cache";
import { cookies } from "next/headers";

import { apiBaseUrl } from "@/lib/api/config";
import { getAddressSchema, listCities, listMarkets, listSubCities, type AddressSchema, type City, type Market, type SubCity } from "@/lib/api/markets";
import { getSession } from "@/lib/session/server";

import { defaultMarket, isMarketCode, MARKET_COOKIE } from "./market";

/*
 * Reference data is the same for every visitor and changes rarely, so it is cached on the server
 * (`use cache`, keyed by the API address and market code: no personal data). A failed call throws
 * inside the cached function, so a failure is never cached; the callers turn it into null.
 */

async function cachedMarkets(baseUrl: string): Promise<Market[]> {
  "use cache";
  cacheLife("hours");
  const result = await listMarkets({ baseUrl });
  if (!result.ok) throw new Error("listMarkets failed");
  return result.data.items;
}

async function cachedCities(baseUrl: string, market: string): Promise<City[]> {
  "use cache";
  cacheLife("hours");
  const result = await listCities({ baseUrl }, market);
  if (!result.ok) throw new Error("listCities failed");
  return result.data.items;
}

async function cachedSubCities(baseUrl: string, market: string, cityId: string): Promise<SubCity[]> {
  "use cache";
  cacheLife("hours");
  const result = await listSubCities({ baseUrl }, market, cityId);
  if (!result.ok) throw new Error("listSubCities failed");
  return result.data.items;
}

async function cachedAddressSchema(baseUrl: string, market: string): Promise<AddressSchema> {
  "use cache";
  cacheLife("hours");
  const result = await getAddressSchema({ baseUrl }, market);
  if (!result.ok) throw new Error("getAddressSchema failed");
  return result.data;
}

async function orNull<T>(load: () => Promise<T>): Promise<T | null> {
  try {
    return await load();
  } catch {
    return null;
  }
}

export function activeMarkets(): Promise<Market[] | null> {
  const baseUrl = apiBaseUrl();
  return baseUrl === null ? Promise.resolve(null) : orNull(() => cachedMarkets(baseUrl));
}

export function citiesOf(market: string): Promise<City[] | null> {
  const baseUrl = apiBaseUrl();
  return baseUrl === null ? Promise.resolve(null) : orNull(() => cachedCities(baseUrl, market));
}

export function subCitiesOf(market: string, cityId: string): Promise<SubCity[] | null> {
  const baseUrl = apiBaseUrl();
  return baseUrl === null ? Promise.resolve(null) : orNull(() => cachedSubCities(baseUrl, market, cityId));
}

export function addressSchemaOf(market: string): Promise<AddressSchema | null> {
  const baseUrl = apiBaseUrl();
  return baseUrl === null ? Promise.resolve(null) : orNull(() => cachedAddressSchema(baseUrl, market));
}

export interface MarketContext {
  /** The market code the website acts in, or null when none is configured. */
  readonly code: string | null;
  /** Whether it is fixed by the signed-in account. */
  readonly fixedBySession: boolean;
  /** The active markets, or null when they could not be loaded. */
  readonly markets: Market[] | null;
}

/** The market of this request (lib/market/market.ts explains the order). */
export async function getMarketContext(): Promise<MarketContext> {
  const session = await getSession();
  const markets = await activeMarkets();
  if (session !== null) return { code: session.market, fixedBySession: true, markets };
  const chosen = (await cookies()).get(MARKET_COOKIE)?.value;
  if (isMarketCode(chosen) && markets?.some((market) => market.code === chosen)) {
    return { code: chosen, fixedBySession: false, markets };
  }
  return { code: defaultMarket(), fixedBySession: false, markets };
}
