import type { Locale } from "@home-service/i18n";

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

/**
 * The UTC instant (ISO 8601, `Z`) of a wall-clock time typed in a `datetime-local` field, read in
 * the market's IANA time zone, or null if the text is not such a time or the time does not exist
 * there (skipped by a daylight-saving change). The engine's own time-zone data decides the offset.
 */
export function zonedLocalToUtc(local: string, timeZone: string): string | null {
  const match = LOCAL.exec(local.trim());
  if (match === null) return null;
  const [, year, month, day, hour, minute] = match.map(Number) as [number, number, number, number, number, number];
  const wall = Date.UTC(year, month - 1, day, hour, minute);
  if (new Date(wall).getUTCDate() !== day || hour > 23 || minute > 59) return null;
  // Two passes find the offset in effect at the instant itself, not at the wall-clock guess.
  let instant = wall - offsetAt(wall, timeZone);
  instant = wall - offsetAt(instant, timeZone);
  if (instant - wall + offsetAt(instant, timeZone) !== 0) return null;
  return new Date(instant).toISOString().replace(".000Z", "Z");
}
