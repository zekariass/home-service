import { createTranslator, type Locale } from "@home-service/i18n/website";

import type { Schedule } from "@/lib/api/booking";
import type { CatalogueNames } from "@/lib/catalogue/server";
import { dateText, endTime, timeText, weekdaysText, type DisplayPreferences } from "@/lib/format/when";

/*
 * Texts shared by the request, offer, order and visit pages: a schedule in words and a service's
 * name. Pure functions of the API's values; nothing here calculates a price.
 */

/** "Every week on Mon, Wed and Fri, from Mon, Dec 28" and "8:00 AM – 12:00 PM", in the service location's time. */
export function scheduleText(locale: Locale, schedule: Schedule, display: DisplayPreferences): { readonly when: string; readonly time: string } {
  const t = createTranslator(locale, "websiteRequests");
  const time = t("schedule.time", { start: timeText(locale, schedule.startTime, display), end: timeText(locale, endTime(schedule.startTime, schedule.durationMinutes), display) });
  if (schedule.type === "ONE_TIME") return { when: dateText(locale, schedule.date, display), time };
  const days = weekdaysText(locale, schedule.days);
  const start = dateText(locale, schedule.startsOn, display);
  const when =
    schedule.endsOn === undefined
      ? t("schedule.weekly", { interval: schedule.intervalWeeks, days, start })
      : t("schedule.weeklyUntil", { interval: schedule.intervalWeeks, days, start, end: dateText(locale, schedule.endsOn, display) });
  return { when, time };
}

/** The service's name (and variant's, when known) in the language; the codes when the catalogue could not be read. */
export function serviceText(names: CatalogueNames, serviceCode: string, variantCode?: string): string {
  const service = names.service(serviceCode) ?? serviceCode;
  if (variantCode === undefined) return service;
  const variant = names.variant(serviceCode, variantCode);
  return variant === null ? service : `${service} · ${variant}`;
}
