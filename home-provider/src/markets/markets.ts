// The active markets (GET /api/v1/markets, public reference data), cached for offline use.
// This is the skeleton's proof that the API client, the offline cache and the Ethiopian
// calendar display work together; P1.K1 follows the same pattern for job details.
import type { Schema } from '@home-service/api-client';
import {
  formatEthiopianDateWithGregorian,
  formatTimeWithEthiopianLocalTime,
  wallClockAt,
  type Locale,
} from '@home-service/i18n/provider';

import type { ApiClient } from '@/api/client';
import type { CachedResource } from '@/cache/offline-cache';

export type Market = Schema<'Market'>;
export type MarketList = Schema<'MarketList'>;

function isMarketList(value: unknown): value is MarketList {
  return (
    typeof value === 'object' &&
    value !== null &&
    Array.isArray((value as MarketList).items) &&
    (value as MarketList).items.every(
      (market) =>
        typeof market?.code === 'string' &&
        typeof market.name === 'string' &&
        typeof market.timeZone === 'string' &&
        typeof market.defaultCurrency?.code === 'string' &&
        Array.isArray(market.languages),
    )
  );
}

export const marketsResource: CachedResource<MarketList> = {
  name: 'markets',
  version: 1,
  // Public reference data that rarely changes. An engineering choice, not a product rule.
  maxAgeMs: 30 * 24 * 60 * 60 * 1000,
  parse: (value) => (isMarketList(value) ? value : undefined),
};

export const MARKETS_CACHE_KEY = 'active';

export function fetchMarkets(api: ApiClient, signal?: AbortSignal): Promise<MarketList> {
  return api.get('/api/v1/markets', { signal });
}

/**
 * "Tahsas 15, 2019 (December 24, 2026)" and "8:00 AM (2:00 local time)" for an instant in the
 * market's time zone, or null when the JavaScript engine cannot convert time zones reliably.
 * `wallClockAt` throws rather than guess (packages/i18n README; issue #45 covers Hermes), and
 * the screen then leaves the line out instead of showing a wrong date.
 */
export function formatInstant(locale: Locale, instant: Date, timeZone: string): { date: string; time: string } | null {
  try {
    const { date, time } = wallClockAt(instant, timeZone);
    return {
      date: formatEthiopianDateWithGregorian(locale, date),
      time: formatTimeWithEthiopianLocalTime(locale, time),
    };
  } catch {
    return null;
  }
}
