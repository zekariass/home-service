import { localTimeToUtc, type LocalTimeResult } from "@/features/catalogue/time";

/** The wall-clock date (YYYY-MM-DD) and time (HH:mm) of an instant in an IANA time zone. */
function wallClock(instant: number, timeZone: string): { date: string; time: string } {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone,
    hourCycle: "h23",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  }).formatToParts(new Date(instant));
  const get = (type: string) => parts.find((part) => part.type === type)?.value ?? "";
  return { date: `${get("year")}-${get("month")}-${get("day")}`, time: `${get("hour")}:${get("minute")}` };
}

/** The calendar day after a YYYY-MM-DD date (pure date arithmetic, no time zone involved). */
function nextDay(date: string): string {
  const [year, month, day] = date.split("-").map(Number) as [number, number, number];
  return new Date(Date.UTC(year, month - 1, day + 1)).toISOString().slice(0, 10);
}

/**
 * "Follow-up tomorrow": `time` (HH:mm, 09:00 by default) on the day after `now`'s date in the
 * market's time zone, as a UTC instant. The market's zone decides "tomorrow", never the browser's
 * or the server's (communications.yaml, TIME: the server never guesses one). A time the zone skips
 * or repeats that day is refused, as a typed one is.
 */
export function tomorrowAt(now: number, timeZone: string, time = "09:00"): LocalTimeResult {
  return localTimeToUtc(`${nextDay(wallClock(now, timeZone).date)}T${time}`, timeZone);
}

/** The value for a `datetime-local` field: `instant`'s wall clock in the market's time zone, to the minute. */
export function localInputValue(instant: number, timeZone: string): string {
  const { date, time } = wallClock(instant, timeZone);
  return `${date}T${time}`;
}
