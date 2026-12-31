// Dates and times as the customer app shows them (Design §13.2). The API sends instants in UTC
// with the IANA time zone of the service location, or local dates; both are shown in that
// place's time, never the phone's. Every date shows the Ethiopian and the Gregorian calendar,
// and every time the international clock and the Ethiopian local time, so neither can be misread
// (the provider app's formatInstant, home-provider/src/markets/markets.ts).
//
// `wallClockAt` throws rather than guess when the JavaScript engine cannot convert time zones
// reliably (packages/i18n README; issue #45 covers Hermes): these functions then answer null, and
// the screen leaves the line out instead of showing a wrong date.
import {
  dayOfWeek,
  ethiopianFromGregorian,
  formatEthiopianDateWithGregorian,
  formatTimeWithEthiopianLocalTime,
  wallClockAt,
  type DayOfWeek,
  type IsoDate,
  type Locale,
} from '@home-service/i18n/mobile';

/** The calendar the customer chose to see first (customer.yaml CustomerProfile.calendarDisplay). */
export type CalendarDisplay = 'GREGORIAN' | 'ETHIOPIAN';

/** "Tahsas 17, 2019 (December 26, 2026)" and "8:00 AM (2:00 local time)", or null. */
export function formatInstant(locale: Locale, instant: string, timeZone: string): { readonly date: string; readonly time: string } | null {
  try {
    const { date, time } = wallClockAt(new Date(instant), timeZone);
    return { date: formatEthiopianDateWithGregorian(locale, date), time: formatTimeWithEthiopianLocalTime(locale, time) };
  } catch {
    return null;
  }
}

/** A local date `YYYY-MM-DD` in both calendars, or null when it is not a valid date. */
export function formatLocalDate(locale: Locale, date: IsoDate): string | null {
  try {
    return formatEthiopianDateWithGregorian(locale, date);
  } catch {
    return null;
  }
}

/** A wall-clock time "HH:MM" in both conventions, or null when it is not one. */
export function formatWallTime(locale: Locale, time: string): string | null {
  try {
    return formatTimeWithEthiopianLocalTime(locale, time);
  } catch {
    return null;
  }
}

/**
 * The date tile of a visit row (Figma "Visit row", 28:2355): the weekday and the day of the month
 * at the service location, in the calendar the customer sees first. Null when the engine cannot
 * convert the time zone.
 */
export function dateTile(instant: string, timeZone: string, calendar: CalendarDisplay): { readonly weekday: DayOfWeek; readonly day: number } | null {
  try {
    const { date } = wallClockAt(new Date(instant), timeZone);
    const day = calendar === 'ETHIOPIAN' ? ethiopianFromGregorian(date).day : Number(date.slice(8, 10));
    return { weekday: dayOfWeek(date), day };
  } catch {
    return null;
  }
}

/** Whole hours and the minutes left over, for "4 hours" and "2 hours 30 minutes". Display only. */
export function durationParts(minutes: number): { readonly hours: number; readonly minutes: number } {
  const whole = Number.isFinite(minutes) && minutes > 0 ? Math.round(minutes) : 0;
  return { hours: Math.floor(whole / 60), minutes: whole % 60 };
}

/** The scheduled length between two instants, in whole minutes (0 when they make no sense). */
export function minutesBetween(startsAt: string, endsAt: string): number {
  const minutes = Math.round((Date.parse(endsAt) - Date.parse(startsAt)) / 60_000);
  return Number.isFinite(minutes) && minutes > 0 ? minutes : 0;
}
