import type { Locale } from "@home-service/i18n/admin";

/**
 * An instant from the API (UTC) as the wall clock of the market's time zone, with the zone named:
 * "4 Jan 2027, 09:00 (Africa/Addis_Ababa)". Gregorian for now; showing the Ethiopian calendar and
 * local time alongside (Design §13.2, shared.calendar) is a follow-up for Admin.
 */
export function formatInstant(locale: Locale, instant: string, timeZone: string): string {
  const date = new Date(instant);
  if (Number.isNaN(date.getTime())) return instant;
  const text = new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short", timeZone, hourCycle: "h23" }).format(date);
  return `${text} (${timeZone})`;
}

const LOCAL = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/;

function offsetAt(utcMillis: number, timeZone: string): number {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone,
    hourCycle: "h23",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  }).formatToParts(new Date(utcMillis));
  const get = (type: string) => Number(parts.find((part) => part.type === type)?.value);
  const asUtc = Date.UTC(get("year"), get("month") - 1, get("day"), get("hour"), get("minute"), get("second"));
  return asUtc - utcMillis;
}

/** Why a typed wall-clock time has no single instant. */
export type LocalTimeProblem = "invalid" | "nonexistent" | "ambiguous";

export type LocalTimeResult = { readonly ok: true; readonly instant: string } | { readonly ok: false; readonly problem: LocalTimeProblem };

const HOUR = 60 * 60 * 1000;

function daysInMonth(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/**
 * The UTC instant (ISO 8601, `Z`) of a wall-clock time typed in a `datetime-local` field, read in
 * the market's IANA time zone. Refused: text that is not such a time (strictly: year 0100 to 9999,
 * month 01 to 12, a day the month has, 00:00 to 23:59), a time that does not exist there (skipped
 * by a daylight-saving change, `nonexistent`) and a time that occurs twice there (the hour repeated
 * when clocks go back, `ambiguous`): the console never picks one of two instants for the maker.
 * The engine's own time-zone data decides the offsets. A time zone changes its offset at most once
 * within a day either side of the time, so the offsets a day before and a day after are the only
 * candidates; each one that maps back to the typed wall clock is an instant it denotes.
 */
export function localTimeToUtc(local: string, timeZone: string): LocalTimeResult {
  const match = LOCAL.exec(local.trim());
  if (match === null) return { ok: false, problem: "invalid" };
  const [year, month, day, hour, minute] = match.slice(1).map(Number) as [number, number, number, number, number];
  if (year < 100 || month < 1 || month > 12 || day < 1 || day > daysInMonth(year, month) || hour > 23 || minute > 59) {
    return { ok: false, problem: "invalid" };
  }
  const wall = Date.UTC(year, month - 1, day, hour, minute);
  const offsets = new Set([offsetAt(wall - 24 * HOUR, timeZone), offsetAt(wall + 24 * HOUR, timeZone)]);
  const instants = [...offsets].map((offset) => wall - offset).filter((instant) => offsetAt(instant, timeZone) === wall - instant);
  if (instants.length === 0) return { ok: false, problem: "nonexistent" };
  if (instants.length > 1) return { ok: false, problem: "ambiguous" };
  return { ok: true, instant: new Date(instants[0]).toISOString().replace(".000Z", "Z") };
}

/** The instant of a typed wall-clock time, or null when `localTimeToUtc` refuses it. */
export function zonedLocalToUtc(local: string, timeZone: string): string | null {
  const result = localTimeToUtc(local, timeZone);
  return result.ok ? result.instant : null;
}
