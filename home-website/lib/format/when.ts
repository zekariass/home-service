import {
  formatEthiopianDate,
  formatTimeWithEthiopianLocalTime,
  formatTwelveHourTime,
  wallClockAt,
  type IsoDate,
  type Locale,
} from "@home-service/i18n/website";

/*
 * Dates and times as the customer chose to see them (customer.yaml CustomerProfile: calendarDisplay
 * and showLocalTime; Design §13.2). The API sends instants in UTC with the IANA time zone of the
 * service location, or a local date and wall-clock time at the service location; both are shown in
 * that place's time, never the browser's. Pure functions, so pages render the same on any server.
 */

export interface DisplayPreferences {
  readonly calendar: "GREGORIAN" | "ETHIOPIAN";
  readonly showLocalTime: boolean;
}

/** When the profile cannot be read: the Gregorian calendar, the international clock. */
export const DEFAULT_DISPLAY: DisplayPreferences = { calendar: "GREGORIAN", showLocalTime: false };

const WEEKDAYS = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"] as const;
export type Weekday = (typeof WEEKDAYS)[number];

/** A local date: "Mon, Dec 28" (Gregorian, the page's language) or the Ethiopian date. */
export function dateText(locale: Locale, date: IsoDate, display: DisplayPreferences): string {
  if (display.calendar === "ETHIOPIAN") return formatEthiopianDate(locale, date);
  return new Intl.DateTimeFormat(locale, { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" }).format(new Date(`${date}T00:00:00Z`));
}

/** A wall-clock time "HH:MM": "8:00 AM", or with the Ethiopian local time beside it. */
export function timeText(locale: Locale, time: string, display: DisplayPreferences): string {
  return display.showLocalTime ? formatTimeWithEthiopianLocalTime(locale, time) : formatTwelveHourTime(locale, time);
}

/** An instant's local date and time at the service location. */
export function localParts(instant: string, timeZone: string): { readonly date: IsoDate; readonly time: string } {
  const { date, time } = wallClockAt(new Date(instant), timeZone);
  return { date, time: `${String(time.hour).padStart(2, "0")}:${String(time.minute).padStart(2, "0")}` };
}

export function instantDateText(locale: Locale, instant: string, timeZone: string, display: DisplayPreferences): string {
  return dateText(locale, localParts(instant, timeZone).date, display);
}

export function instantTimeText(locale: Locale, instant: string, timeZone: string, display: DisplayPreferences): string {
  return timeText(locale, localParts(instant, timeZone).time, display);
}

/**
 * The wall-clock time `minutes` after "HH:MM", on a 24-hour clock (a visit that runs past midnight
 * ends the next day; only the time is shown). Time arithmetic for display, never a price.
 */
export function endTime(start: string, minutes: number): string {
  const [hours = 0, mins = 0] = start.split(":").map(Number);
  const total = (((hours * 60 + mins + minutes) % 1440) + 1440) % 1440;
  return `${String(Math.floor(total / 60)).padStart(2, "0")}:${String(total % 60).padStart(2, "0")}`;
}

/** Weekdays in the language, in week order, as a list: "Mon, Wed, and Fri". */
export function weekdaysText(locale: Locale, days: readonly Weekday[]): string {
  const format = new Intl.DateTimeFormat(locale, { weekday: "short", timeZone: "UTC" });
  // 2024-01-01 was a Monday.
  const names = WEEKDAYS.flatMap((day, index) => (days.includes(day) ? [format.format(new Date(Date.UTC(2024, 0, 1 + index)))] : []));
  return new Intl.ListFormat(locale, { style: "short", type: "conjunction" }).format(names);
}

/** Whole hours and minutes from now until a deadline; null once it has passed. */
export function remaining(deadline: string, now: number): { readonly hours: number; readonly minutes: number } | null {
  const left = Date.parse(deadline) - now;
  if (!Number.isFinite(left) || left <= 0) return null;
  const minutes = Math.max(1, Math.ceil(left / 60_000));
  return { hours: Math.floor(minutes / 60), minutes: minutes % 60 };
}
