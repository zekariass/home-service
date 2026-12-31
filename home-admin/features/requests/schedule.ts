import { createTranslator, type Locale } from "@home-service/i18n/admin";

import type { InputError, Schedule, Weekday } from "./api";

/*
 * The offer builder's schedule: read from the submitted form into the contract's Schedule
 * (booking.yaml OneTimeSchedule and WeeklySchedule) and shown back as text. Only the shapes are
 * checked here (a real date, HH:MM, whole minutes); whether the time is acceptable (lead time,
 * the provider's availability) is the backend's decision (422 `too_soon` and the like).
 */

export const WEEKDAYS: readonly Weekday[] = ["MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY"];

const DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const TIME = /^([01][0-9]|2[0-3]):[0-5][0-9]$/;
const WHOLE = /^[0-9]{1,5}$/;

type Fields = Pick<FormData, "get" | "getAll">;

function text(fields: Fields, name: string): string {
  const value = fields.get(name);
  return typeof value === "string" ? value.trim() : "";
}

/** A calendar date as the contract's `format: date`: a real day, years 1000 to 9999. */
export function isDate(value: string): boolean {
  const match = DATE.exec(value);
  if (match === null) return false;
  const [year, month, day] = match.slice(1).map(Number) as [number, number, number];
  if (year < 1000 || month < 1 || month > 12 || day < 1) return false;
  return day <= new Date(Date.UTC(year, month, 0)).getUTCDate();
}

function wholeNumber(value: string, min: number, max: number): number | null {
  if (!WHOLE.test(value)) return null;
  const number = Number.parseInt(value, 10);
  return number >= min && number <= max ? number : null;
}

/** The schedule the form describes, or the errors (JSON pointers into the request body). */
export function scheduleFrom(fields: Fields, errors: InputError[]): Schedule | null {
  const type = text(fields, "scheduleType");
  const startTime = text(fields, "startTime");
  const duration = wholeNumber(text(fields, "durationMinutes"), 1, 1440);
  const before = errors.length;
  if (!TIME.test(startTime)) errors.push({ pointer: "/schedule/startTime", code: startTime === "" ? "required" : "invalid" });
  if (duration === null) errors.push({ pointer: "/schedule/durationMinutes", code: text(fields, "durationMinutes") === "" ? "required" : "out_of_range" });
  if (type === "ONE_TIME") {
    const date = text(fields, "date");
    if (!isDate(date)) errors.push({ pointer: "/schedule/date", code: date === "" ? "required" : "invalid" });
    if (errors.length > before || duration === null) return null;
    return { type: "ONE_TIME", date, startTime, durationMinutes: duration };
  }
  if (type === "WEEKLY") {
    const startsOn = text(fields, "startsOn");
    const endsOn = text(fields, "endsOn");
    const chosen = fields.getAll("days").filter((day): day is string => typeof day === "string");
    const days = WEEKDAYS.filter((day) => chosen.includes(day));
    const interval = wholeNumber(text(fields, "intervalWeeks"), 1, 52);
    if (!isDate(startsOn)) errors.push({ pointer: "/schedule/startsOn", code: startsOn === "" ? "required" : "invalid" });
    if (endsOn !== "" && !isDate(endsOn)) errors.push({ pointer: "/schedule/endsOn", code: "invalid" });
    if (days.length === 0 || days.length !== chosen.length) errors.push({ pointer: "/schedule/days", code: "required" });
    if (interval === null) errors.push({ pointer: "/schedule/intervalWeeks", code: "out_of_range" });
    if (errors.length > before || duration === null || interval === null) return null;
    const weekly: Schedule = { type: "WEEKLY", startsOn, days, startTime, durationMinutes: duration, intervalWeeks: interval };
    return endsOn === "" ? weekly : { ...weekly, endsOn };
  }
  errors.push({ pointer: "/schedule/type", code: "required" });
  return null;
}

/**
 * A schedule as one line, in the service location's own wall-clock terms (the contract's dates
 * and times are local there): "2027-01-09 · 08:00 · 240 min". Gregorian and the 24-hour clock for
 * now; the Ethiopian calendar and local time (Design §13.2) are a follow-up for Admin.
 */
export function scheduleText(locale: Locale, schedule: Schedule): string {
  const t = createTranslator(locale, "adminRequests");
  if (schedule.type === "ONE_TIME") {
    return t("schedule.oneTime", { date: schedule.date, time: schedule.startTime, minutes: schedule.durationMinutes });
  }
  const days = schedule.days.map((day) => t("schedule.weekday", { day })).join(", ");
  return t("schedule.weekly", {
    days,
    time: schedule.startTime,
    minutes: schedule.durationMinutes,
    interval: schedule.intervalWeeks,
    startsOn: schedule.startsOn,
    endsOn: schedule.endsOn ?? "",
    hasEnd: String(schedule.endsOn !== undefined),
  });
}
