// Ethiopian calendar and Ethiopian local time (Design §13.2, Appendix A "Local time (Ethiopia)"),
// the TypeScript twin of the backend's com.homeservice.api.shared.calendar. Both are pinned by the
// same test vectors, contracts/test-vectors/ethiopian-calendar.json, so change one only together
// with the other.
//
// Everything here is presentation: the platform stores Gregorian dates and UTC instants with the
// IANA time zone of the service location (Design §15.5). Convert an instant to the wall-clock date
// and time in that zone first (wallClockAt), then show it with these functions. Nothing here picks
// a default time zone: it comes from the market or city (for example "Africa/Addis_Ababa").
//
// Errors are RangeErrors, where the Java half throws DateTimeException.

import { twoDigits } from './text';

/** An ISO 8601 calendar date in the Gregorian calendar, `YYYY-MM-DD`, as the API sends it. */
export type IsoDate = string;

/**
 * A date in the Ethiopian calendar (Amete Mihret era). Get one from `ethiopianDate` (which
 * validates) or `ethiopianFromGregorian`.
 */
export interface EthiopianDate {
  /** The Ethiopian year, for example 2019. */
  readonly year: number;
  /** 1 (Meskerem) to 13 (Pagume). */
  readonly month: number;
  /** 1 to 30, or for Pagume 1 to 5 (6 in a leap year). */
  readonly day: number;
}

/** A wall-clock time in the market's time zone. Seconds, if any, are dropped for display. */
export interface WallClockTime {
  /** 0 to 23. */
  readonly hour: number;
  /** 0 to 59. */
  readonly minute: number;
  /** 0 to 59; optional. */
  readonly second?: number;
}

/**
 * The part of the day that goes with an Ethiopian local-time hour: the local clock counts 1 to 12
 * twice a day, so "2:00 local time" needs a day period, or the international time beside it.
 * Boundaries: CLDR 49.1 `am` rules (night 00:00, morning 06:00, afternoon 12:00, evening 18:00).
 */
export type EthiopianDayPeriod = 'NIGHT' | 'MORNING' | 'AFTERNOON' | 'EVENING';

/** The day periods, in the order of the day. */
export const ethiopianDayPeriods: readonly EthiopianDayPeriod[] = ['NIGHT', 'MORNING', 'AFTERNOON', 'EVENING'];

/** A time of day in the Ethiopian local-time convention, whose 12-hour clock starts at 6:00. */
export interface EthiopianLocalTime {
  /** The local-time hour, 1 to 12. */
  readonly hour: number;
  /** The minute, 0 to 59, the same as the international time's. */
  readonly minute: number;
  readonly dayPeriod: EthiopianDayPeriod;
}

/** ISO day names, MONDAY to SUNDAY. The day of the week is the same in both calendars. */
export type DayOfWeek = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

const DAYS_OF_WEEK: readonly DayOfWeek[] = [
  'MONDAY',
  'TUESDAY',
  'WEDNESDAY',
  'THURSDAY',
  'FRIDAY',
  'SATURDAY',
  'SUNDAY',
];

/**
 * The Gregorian dates that can be converted, inclusive. They cover every date the platform shows
 * with a wide margin and include the non-leap century years 1900 and 2100. Dates outside are
 * rejected, as in the Java half, so the two never disagree on untested ground.
 */
export const ethiopianCalendarRange = { gregorianFrom: '1900-01-01', gregorianTo: '2199-12-31' } as const;

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
// HH:mm, HH:mm:ss or HH:mm:ss.fraction, as java.time.LocalTime.parse accepts them.
const WALL_CLOCK = /^(\d{2}):(\d{2})(?::(\d{2})(?:\.\d{1,9})?)?$/;

/** Days from 1970-01-01 to a proleptic Gregorian date (H. Hinnant's days_from_civil). */
function epochDayOfGregorian(year: number, month: number, day: number): number {
  const y = month <= 2 ? year - 1 : year;
  const era = Math.floor(y / 400);
  const yearOfEra = y - era * 400;
  const dayOfYear = Math.floor((153 * (month > 2 ? month - 3 : month + 9) + 2) / 5) + day - 1;
  const dayOfEra = yearOfEra * 365 + Math.floor(yearOfEra / 4) - Math.floor(yearOfEra / 100) + dayOfYear;
  return era * 146097 + dayOfEra - 719468;
}

/** The proleptic Gregorian date of a day count from 1970-01-01 (H. Hinnant's civil_from_days). */
function gregorianOfEpochDay(epochDay: number): IsoDate {
  const z = epochDay + 719468;
  const era = Math.floor(z / 146097);
  const dayOfEra = z - era * 146097;
  const yearOfEra = Math.floor(
    (dayOfEra - Math.floor(dayOfEra / 1460) + Math.floor(dayOfEra / 36524) - Math.floor(dayOfEra / 146096)) / 365,
  );
  const dayOfYear = dayOfEra - (365 * yearOfEra + Math.floor(yearOfEra / 4) - Math.floor(yearOfEra / 100));
  const shiftedMonth = Math.floor((5 * dayOfYear + 2) / 153);
  const day = dayOfYear - Math.floor((153 * shiftedMonth + 2) / 5) + 1;
  const month = shiftedMonth < 10 ? shiftedMonth + 3 : shiftedMonth - 9;
  const year = yearOfEra + era * 400 + (month <= 2 ? 1 : 0);
  return `${String(year).padStart(4, '0')}-${twoDigits(month)}-${twoDigits(day)}`;
}

function isGregorianLeapYear(year: number): boolean {
  return (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0;
}

function gregorianMonthLength(year: number, month: number): number {
  if (month === 2) {
    return isGregorianLeapYear(year) ? 29 : 28;
  }
  return month === 4 || month === 6 || month === 9 || month === 11 ? 30 : 31;
}

/** Parses `YYYY-MM-DD` strictly and returns its epoch day; rejects dates that do not exist. */
function epochDayOfIsoDate(date: IsoDate): number {
  const match = ISO_DATE.exec(date);
  if (match === null) {
    throw new RangeError(`Invalid ISO date "${date}": expected YYYY-MM-DD`);
  }
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  if (month < 1 || month > 12 || day < 1 || day > gregorianMonthLength(year, month)) {
    throw new RangeError(`Invalid ISO date "${date}": no such day`);
  }
  return epochDayOfGregorian(year, month, day);
}

const MIN_EPOCH_DAY = epochDayOfIsoDate(ethiopianCalendarRange.gregorianFrom);
const MAX_EPOCH_DAY = epochDayOfIsoDate(ethiopianCalendarRange.gregorianTo);

/** Epoch day of year 1, Meskerem 1: 27 August 8 CE in the proleptic Gregorian calendar. */
const EPOCH_DAY_OF_YEAR_ONE = epochDayOfGregorian(8, 8, 27);

const DAYS_IN_FOUR_YEARS = 365 * 4 + 1;

/** Days from year 1, Meskerem 1 to the given year's Meskerem 1. */
function daysBeforeYear(year: number): number {
  return 365 * (year - 1) + Math.floor(year / 4);
}

function epochDayOfEthiopian(year: number, month: number, day: number): number {
  return EPOCH_DAY_OF_YEAR_ONE + daysBeforeYear(year) + 30 * (month - 1) + (day - 1);
}

function requireInteger(value: number, name: string): void {
  if (!Number.isInteger(value)) {
    throw new RangeError(`Invalid ${name} ${value}: must be an integer`);
  }
}

/** Whether an Ethiopian year is a leap year, in which Pagume has 6 days: `year mod 4 == 3`. */
export function isEthiopianLeapYear(year: number): boolean {
  requireInteger(year, 'Ethiopian year');
  return ((year % 4) + 4) % 4 === 3;
}

/**
 * The number of days in an Ethiopian month: 30, or for Pagume (13) 5, or 6 in a leap year.
 * @throws RangeError if the month is not 1 to 13
 */
export function ethiopianMonthLength(year: number, month: number): number {
  requireInteger(month, 'Ethiopian month');
  if (month < 1 || month > 13) {
    throw new RangeError(`Invalid Ethiopian month ${month}: must be 1 to 13`);
  }
  if (month !== 13) {
    return 30;
  }
  return isEthiopianLeapYear(year) ? 6 : 5;
}

/**
 * Returns the Ethiopian date with these fields.
 * @throws RangeError if the month or day does not exist in that year (for example Pagume 6 in a
 * common year), or the date is outside `ethiopianCalendarRange`
 */
export function ethiopianDate(year: number, month: number, day: number): EthiopianDate {
  requireInteger(year, 'Ethiopian year');
  requireInteger(day, 'Ethiopian day');
  const length = ethiopianMonthLength(year, month);
  if (day < 1 || day > length) {
    throw new RangeError(`Invalid Ethiopian date ${year}-${month}-${day}: month ${month} of ${year} has ${length} days`);
  }
  const epochDay = epochDayOfEthiopian(year, month, day);
  if (epochDay < MIN_EPOCH_DAY || epochDay > MAX_EPOCH_DAY) {
    throw new RangeError(
      `Ethiopian date ${year}-${month}-${day} is outside the supported range (Gregorian ` +
        `${ethiopianCalendarRange.gregorianFrom} to ${ethiopianCalendarRange.gregorianTo})`,
    );
  }
  return Object.freeze({ year, month, day });
}

/**
 * Converts a Gregorian date to the Ethiopian calendar.
 * @param date `YYYY-MM-DD`, within `ethiopianCalendarRange`
 * @throws RangeError if the date is not a valid ISO date or is outside the supported range
 */
export function ethiopianFromGregorian(date: IsoDate): EthiopianDate {
  const epochDay = epochDayOfIsoDate(date);
  if (epochDay < MIN_EPOCH_DAY || epochDay > MAX_EPOCH_DAY) {
    throw new RangeError(
      `Gregorian date ${date} is outside the supported range ` +
        `${ethiopianCalendarRange.gregorianFrom} to ${ethiopianCalendarRange.gregorianTo}`,
    );
  }
  // Days since year 1, Meskerem 1. Positive throughout the supported range.
  const days = epochDay - EPOCH_DAY_OF_YEAR_ONE;
  // Every 4-year cycle has 1461 days and ends with the leap year (year mod 4 == 3 has 366 days).
  const year = Math.floor((4 * days + 1463) / DAYS_IN_FOUR_YEARS);
  const dayOfYear = days - daysBeforeYear(year);
  return ethiopianDate(year, Math.floor(dayOfYear / 30) + 1, (dayOfYear % 30) + 1);
}

/**
 * Converts an Ethiopian date to the Gregorian calendar.
 * @throws RangeError if the date does not exist or is outside the supported range
 */
export function gregorianFromEthiopian(date: EthiopianDate): IsoDate {
  const valid = ethiopianDate(date.year, date.month, date.day);
  return gregorianOfEpochDay(epochDayOfEthiopian(valid.year, valid.month, valid.day));
}

/**
 * The day of the week of a Gregorian date, which is the same in both calendars.
 * @throws RangeError if the date is not a valid ISO date
 */
export function dayOfWeek(date: IsoDate): DayOfWeek {
  // 1970-01-01 was a Thursday, index 3 from Monday.
  const index = (((epochDayOfIsoDate(date) + 3) % 7) + 7) % 7;
  return DAYS_OF_WEEK[index] as DayOfWeek;
}

/**
 * Parses `HH:mm`, `HH:mm:ss` or `HH:mm:ss.fraction` (24-hour) as `java.time.LocalTime.parse` does.
 * The fraction is ignored.
 * @throws RangeError if the text is not such a time
 */
export function parseWallClockTime(text: string): WallClockTime {
  const match = WALL_CLOCK.exec(text);
  if (match === null) {
    throw new RangeError(`Invalid wall-clock time "${text}": expected HH:mm or HH:mm:ss`);
  }
  const hour = Number(match[1]);
  const minute = Number(match[2]);
  const second = match[3] === undefined ? 0 : Number(match[3]);
  if (hour > 23 || minute > 59 || second > 59) {
    throw new RangeError(`Invalid wall-clock time "${text}"`);
  }
  return Object.freeze({ hour, minute, second });
}

/**
 * Validates a wall-clock time, or parses its `HH:mm[:ss]` text.
 * @throws RangeError if it is not a time of day
 */
export function toWallClockTime(time: WallClockTime | string): WallClockTime {
  if (typeof time === 'string') {
    return parseWallClockTime(time);
  }
  const { hour, minute, second = 0 } = time;
  requireInteger(hour, 'hour');
  requireInteger(minute, 'minute');
  requireInteger(second, 'second');
  if (hour < 0 || hour > 23 || minute < 0 || minute > 59 || second < 0 || second > 59) {
    throw new RangeError(`Invalid wall-clock time ${hour}:${minute}:${second}`);
  }
  return Object.freeze({ hour, minute, second });
}

/** The day period of a wall-clock time in the market's time zone. */
export function dayPeriodOf(time: WallClockTime | string): EthiopianDayPeriod {
  const { hour } = toWallClockTime(time);
  if (hour < 6) {
    return 'NIGHT';
  }
  if (hour < 12) {
    return 'MORNING';
  }
  if (hour < 18) {
    return 'AFTERNOON';
  }
  return 'EVENING';
}

/**
 * Returns the Ethiopian local time with these fields. The hour must belong to the day period:
 * morning (06:00 to 11:59) and evening (18:00 to 23:59) have local hours 12 and 1 to 5; afternoon
 * (12:00 to 17:59) and night (00:00 to 05:59) have local hours 6 to 11.
 * @throws RangeError if the hour is not 1 to 12, the minute not 0 to 59, the day period unknown, or
 * the hour does not occur in the day period (for example 3:00 at night)
 */
export function ethiopianLocalTime(hour: number, minute: number, dayPeriod: EthiopianDayPeriod): EthiopianLocalTime {
  requireInteger(hour, 'Ethiopian local-time hour');
  requireInteger(minute, 'minute');
  if (!ethiopianDayPeriods.includes(dayPeriod)) {
    throw new RangeError(`Invalid day period ${String(dayPeriod)}`);
  }
  if (hour < 1 || hour > 12) {
    throw new RangeError(`Invalid Ethiopian local-time hour ${hour}: must be 1 to 12`);
  }
  if (minute < 0 || minute > 59) {
    throw new RangeError(`Invalid minute ${minute}: must be 0 to 59`);
  }
  const twelveToFive = hour === 12 || hour <= 5;
  const periodStartsAtTwelve = dayPeriod === 'MORNING' || dayPeriod === 'EVENING';
  if (twelveToFive !== periodStartsAtTwelve) {
    throw new RangeError(
      `Invalid Ethiopian local time ${hour}:${twoDigits(minute)} ${dayPeriod}: it has local hours ` +
        (periodStartsAtTwelve ? '12 and 1 to 5' : '6 to 11'),
    );
  }
  return Object.freeze({ hour, minute, dayPeriod });
}

/**
 * Converts a wall-clock time to Ethiopian local time: 6:00 is 12:00 local time, 7:00 is 1:00 and
 * 8:00 is 2:00; the count starts again at 18:00. Seconds are dropped, never rounded.
 * @param time a wall-clock time in the market's time zone, or its `HH:mm[:ss]` text
 */
export function toEthiopianLocalTime(time: WallClockTime | string): EthiopianLocalTime {
  const { hour, minute } = toWallClockTime(time);
  const local = (hour + 6) % 12;
  return ethiopianLocalTime(local === 0 ? 12 : local, minute, dayPeriodOf({ hour, minute }));
}

/** The instants whose wall-clock date is in years 1 to 9999 in every time zone (offsets stay within 18 hours). */
const FIRST_INSTANT = Date.parse('0001-01-02T00:00:00Z');
const LAST_INSTANT = Date.parse('9999-12-30T23:59:59.999Z');
const MAX_ZONE_OFFSET_MS = 18 * 3_600_000;

const wallClockFormatters = new Map<string, Intl.DateTimeFormat>();

function wallClockFormatter(timeZone: string): Intl.DateTimeFormat {
  let formatter = wallClockFormatters.get(timeZone);
  if (formatter === undefined) {
    // Throws a RangeError for an unknown time zone; nothing is cached then.
    formatter = new Intl.DateTimeFormat('en-US', {
      timeZone,
      calendar: 'gregory',
      numberingSystem: 'latn',
      hourCycle: 'h23',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    });
    wallClockFormatters.set(timeZone, formatter);
  }
  return formatter;
}

/**
 * The wall-clock date and time of an instant in an IANA time zone, for example the market's
 * "Africa/Addis_Ababa". This is the step before every display function here: the API sends UTC
 * instants, and Ethiopian dates and local times are of the wall clock at the service location.
 * Uses the engine's time-zone data (`Intl.DateTimeFormat`).
 *
 * The engine's answer is checked, not trusted: every part must be Latin digits, the date and time
 * must exist, and they must lie within 18 hours of the instant (so a part the engine labelled
 * wrongly fails here instead of showing a wrong date). An hour of 24, which some engines give
 * for midnight despite `hourCycle: 'h23'`, is read as 0 of the same date.
 *
 * Hermes (Expo) does not document `formatToParts`, and its iOS implementation labels parts by
 * their position in the pattern: verify on a device before mobile uses this
 * (https://github.com/zekariass/home-service/issues/45).
 * @throws RangeError if the time zone is unknown, the instant is invalid or outside years 1 to
 * 9999, or the engine's answer fails the checks above
 */
export function wallClockAt(instant: Date, timeZone: string): { readonly date: IsoDate; readonly time: WallClockTime } {
  const time = instant.getTime();
  if (Number.isNaN(time)) {
    throw new RangeError('Invalid instant');
  }
  if (time < FIRST_INSTANT || time > LAST_INSTANT) {
    throw new RangeError(`Instant ${instant.toISOString()} is outside the years 1 to 9999`);
  }
  const parts = wallClockFormatter(timeZone).formatToParts(instant);
  const fail = (why: string): never => {
    throw new RangeError(`Cannot read the wall clock of ${instant.toISOString()} in ${timeZone}: ${why}`);
  };
  const part = (type: Intl.DateTimeFormatPartTypes): number => {
    const found = parts.filter((p) => p.type === type);
    const value = found[0]?.value;
    if (found.length !== 1 || value === undefined || !/^\d{1,4}$/.test(value)) {
      return fail(`the engine gave ${type} ${JSON.stringify(found.map((p) => p.value))}`);
    }
    return Number(value);
  };
  const year = part('year');
  const month = part('month');
  const day = part('day');
  const rawHour = part('hour');
  const date = `${String(year).padStart(4, '0')}-${twoDigits(month)}-${twoDigits(day)}`;
  let epochDay: number;
  let wallClockTime: WallClockTime;
  try {
    epochDay = epochDayOfIsoDate(date);
    wallClockTime = toWallClockTime({ hour: rawHour === 24 ? 0 : rawHour, minute: part('minute'), second: part('second') });
  } catch (error) {
    return fail(error instanceof Error ? error.message : String(error));
  }
  const wallMs =
    epochDay * 86_400_000 +
    wallClockTime.hour * 3_600_000 +
    wallClockTime.minute * 60_000 +
    (wallClockTime.second ?? 0) * 1000;
  if (Math.abs(wallMs - Math.floor(time / 1000) * 1000) > MAX_ZONE_OFFSET_MS) {
    fail(`${date} ${twoDigits(wallClockTime.hour)}:${twoDigits(wallClockTime.minute)} is more than 18 hours from it`);
  }
  return Object.freeze({ date, time: wallClockTime });
}
