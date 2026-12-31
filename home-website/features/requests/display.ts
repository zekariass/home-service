import "server-only";

import type { Locale } from "@home-service/i18n/website";
import { io } from "next/cache";

import { addressFormModel, addressSummary } from "@/features/addresses/model";
import { addressReference } from "@/features/addresses/reference";
import { getMyCustomerProfile } from "@/lib/api/customer";
import type { CustomerCaller } from "@/lib/api/customer";
import { DEFAULT_DISPLAY, type DisplayPreferences } from "@/lib/format/when";
import { activeMarkets } from "@/lib/market/server";

/**
 * How the signed-in customer sees dates and times (customer.yaml CustomerProfile calendarDisplay
 * and showLocalTime), and the market's time zone for instants that carry none (a request's
 * submission time). Either falls back quietly: a page never fails because the profile could not be
 * read; it then shows the Gregorian calendar.
 */
export async function displayContext(caller: CustomerCaller): Promise<{ readonly display: DisplayPreferences; readonly timeZone: string }> {
  const [profile, markets] = await Promise.all([getMyCustomerProfile(caller), activeMarkets()]);
  const display: DisplayPreferences = profile.ok ? { calendar: profile.data.calendarDisplay, showLocalTime: profile.data.showLocalTime } : DEFAULT_DISPLAY;
  const timeZone = markets?.find((market) => market.code === caller.market)?.timeZone ?? "UTC";
  return { display, timeZone };
}

/**
 * Summarises service-location values ("Bole, Addis Ababa, near Sample Plaza") in the market's
 * address format, as saved addresses are (features/addresses). Null when the format cannot be read
 * or nothing is left to show; a pin is never shown as numbers here. Personal data: never logged.
 */
export async function locationSummarizer(locale: Locale, market: string): Promise<(values: Readonly<Record<string, string>>) => string | null> {
  const reference = await addressReference(market);
  if (reference === null) return () => null;
  const model = addressFormModel(locale, reference.schema, reference.cities, reference.subCities);
  return (values) => {
    const summary = addressSummary({ values: { ...values } }, model);
    return summary === "" ? null : summary;
  };
}

/**
 * The time of this request, for deadlines and countdowns (an offer's expiry, the quote SLA). Read
 * after `io()`, so the page is rendered for each request and never prerendered with a stale time.
 */
export async function requestTime(): Promise<number> {
  await io();
  return Date.now();
}
