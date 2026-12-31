// Display text for Ethiopian dates and Ethiopian local time, from the `calendar` message files
// (en/calendar.json, am/calendar.json). The layouts mirror the backend: English is Design §13.2's
// "8:00 AM (2:00 local time)" (shared.calendar.EthiopianTimeFormatter, pinned by the shared test
// vectors), Amharic is "2:00 ጥዋት (08:00)" (communications' TemplateValueFormatter).
//
// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/10, open question 1, and
// https://github.com/zekariass/home-service/issues/24): the Amharic time layout and the layout of an
// Ethiopian date with the Gregorian one alongside have no source yet. They copy the backend's
// placeholders, so both ends show the same text, and stay needs-review until the owner and a
// native speaker settle them.

import {
  ethiopianFromGregorian,
  gregorianFromEthiopian,
  toEthiopianLocalTime,
  toWallClockTime,
  type EthiopianDate,
  type EthiopianDayPeriod,
  type IsoDate,
  type WallClockTime,
} from './calendar';
import { plainSpaces, twoDigits } from './text';
import { createTranslator, type Translator } from './generated/catalogs/shared';
import type { Locale } from './generated/locales';
import { isLocale } from './translator';

/**
 * How each language shows a time with its Ethiopian local time. English puts the international
 * 12-hour time first, as Design §13.2 does. Amharic puts the local time first, with its day period,
 * and the international time on the 24-hour clock: CLDR's Amharic AM and PM words are the same as
 * the morning and afternoon day periods, so "8:00 ጥዋት" beside a local time could be read either way.
 * Typed by `Locale`, so a new language has to choose.
 */
const TIME_LAYOUT: Readonly<
  Record<Locale, { readonly internationalClock: 'twelveHour' | 'twentyFourHour'; readonly localDayPeriod: boolean }>
> = {
  en: { internationalClock: 'twelveHour', localDayPeriod: false },
  am: { internationalClock: 'twentyFourHour', localDayPeriod: true },
};

const DAY_PERIOD_KEYS = {
  NIGHT: 'dayPeriod.night',
  MORNING: 'dayPeriod.morning',
  AFTERNOON: 'dayPeriod.afternoon',
  EVENING: 'dayPeriod.evening',
} as const satisfies Record<EthiopianDayPeriod, string>;

const MONTH_KEYS = [
  'month.1',
  'month.2',
  'month.3',
  'month.4',
  'month.5',
  'month.6',
  'month.7',
  'month.8',
  'month.9',
  'month.10',
  'month.11',
  'month.12',
  'month.13',
] as const;

/** A RangeError, like the rest of this module, for a locale the package has no messages for. */
function requireLocale(locale: Locale): Locale {
  if (!isLocale(locale)) {
    throw new RangeError(`Unsupported locale ${String(locale)}`);
  }
  return locale;
}

function messages(locale: Locale): Translator<'calendar'> {
  return createTranslator(requireLocale(locale), 'calendar');
}

const gregorianDateFormatters = new Map<Locale, Intl.DateTimeFormat>();

/**
 * The engine's long Gregorian date format for a language, one per language. Hermes (Expo) does
 * not document `dateStyle`, and on iOS ignores `numberingSystem` and does not recognise
 * `calendar: 'gregory'`: verify on a device before mobile uses this
 * (https://github.com/zekariass/home-service/issues/45).
 */
function gregorianDateFormatter(locale: Locale): Intl.DateTimeFormat {
  let formatter = gregorianDateFormatters.get(locale);
  if (formatter === undefined) {
    formatter = new Intl.DateTimeFormat(locale, {
      dateStyle: 'long',
      calendar: 'gregory',
      numberingSystem: 'latn',
      timeZone: 'UTC',
    });
    gregorianDateFormatters.set(locale, formatter);
  }
  return formatter;
}

/**
 * The name of an Ethiopian month, for example "Meskerem" or "መስከረም".
 * @param month 1 (Meskerem) to 13 (Pagume)
 * @throws RangeError if the month is not 1 to 13
 */
export function ethiopianMonthName(locale: Locale, month: number): string {
  const key = Number.isInteger(month) ? MONTH_KEYS[month - 1] : undefined;
  if (key === undefined) {
    throw new RangeError(`Invalid Ethiopian month ${month}: must be 1 to 13`);
  }
  return messages(locale)(key);
}

/** The name of a day period, for example "morning" or "ጥዋት". */
export function ethiopianDayPeriodName(locale: Locale, dayPeriod: EthiopianDayPeriod): string {
  const key = Object.hasOwn(DAY_PERIOD_KEYS, dayPeriod) ? DAY_PERIOD_KEYS[dayPeriod] : undefined;
  if (key === undefined) {
    throw new RangeError(`Invalid day period ${String(dayPeriod)}`);
  }
  return messages(locale)(key);
}

/**
 * An Ethiopian date, for example "Tahsas 15, 2019" or "ታኅሣሥ 15, 2019". Give it the Gregorian date
 * (it converts) or an `EthiopianDate`.
 * @throws RangeError if the date is invalid or outside the supported range
 */
export function formatEthiopianDate(locale: Locale, date: IsoDate | EthiopianDate): string {
  if (typeof date !== 'string') {
    // Validates a hand-built EthiopianDate (Pagume 6 in a common year, out of range).
    gregorianFromEthiopian(date);
  }
  const ethiopian = typeof date === 'string' ? ethiopianFromGregorian(date) : date;
  // Day and year as text: ICU would group the year's digits ("2,019").
  return messages(locale)('date.ethiopian', {
    month: ethiopianMonthName(locale, ethiopian.month),
    day: String(ethiopian.day),
    year: String(ethiopian.year),
  });
}

/**
 * The Ethiopian date with the Gregorian date alongside (Design §13.2: "with Gregorian dates
 * alongside on key screens"), for example "Tahsas 15, 2019 (December 24, 2026)". The Gregorian
 * part is the engine's long date format for the language (CLDR data, as ICU gives the backend), so
 * its exact Amharic form depends on the engine's CLDR version.
 * @param date `YYYY-MM-DD`, the wall-clock date in the market's time zone
 * @throws RangeError if the date is invalid or outside the supported range
 */
export function formatEthiopianDateWithGregorian(locale: Locale, date: IsoDate): string {
  const ethiopianDate = formatEthiopianDate(locale, date);
  const [year, month, day] = date.split('-').map(Number) as [number, number, number];
  const gregorianDate = gregorianDateFormatter(locale).format(new Date(Date.UTC(year, month - 1, day)));
  return messages(locale)('date.ethiopianWithGregorian', {
    ethiopianDate,
    gregorianDate: plainSpaces(gregorianDate),
  });
}

/**
 * A wall-clock time on the international 12-hour clock, for example "8:00 AM", "12:00 PM" at noon
 * and "12:00 AM" at midnight. Seconds are dropped. Prefer `formatTimeWithEthiopianLocalTime` where
 * a time could be read in either convention.
 */
export function formatTwelveHourTime(locale: Locale, time: WallClockTime | string): string {
  const { hour, minute } = toWallClockTime(time);
  const twelve = hour % 12;
  return messages(locale)('time.twelveHour', {
    time: `${twelve === 0 ? 12 : twelve}:${twoDigits(minute)}`,
    meridiem: hour < 12 ? 'am' : 'pm',
  });
}

/**
 * The Ethiopian local time with its day period, for example "2:00 morning" or "2:00 ጥዋት" for 08:00.
 * Seconds are dropped.
 */
export function formatEthiopianLocalTime(locale: Locale, time: WallClockTime | string): string {
  const local = toEthiopianLocalTime(time);
  return messages(locale)('time.localWithDayPeriod', {
    time: `${local.hour}:${twoDigits(local.minute)}`,
    dayPeriod: ethiopianDayPeriodName(locale, local.dayPeriod),
  });
}

/**
 * A wall-clock time in both conventions, so it cannot be misread (Design §13.2): in English
 * "8:00 AM (2:00 local time)", in Amharic "2:00 ጥዋት (08:00)". Seconds are dropped.
 * @param time a wall-clock time in the market's time zone (convert an instant with `wallClockAt`)
 */
export function formatTimeWithEthiopianLocalTime(locale: Locale, time: WallClockTime | string): string {
  const wallClock = toWallClockTime(time);
  const local = toEthiopianLocalTime(wallClock);
  const layout = TIME_LAYOUT[requireLocale(locale)];
  const internationalTime =
    layout.internationalClock === 'twelveHour'
      ? formatTwelveHourTime(locale, wallClock)
      : `${twoDigits(wallClock.hour)}:${twoDigits(wallClock.minute)}`;
  const localTime = layout.localDayPeriod
    ? formatEthiopianLocalTime(locale, wallClock)
    : `${local.hour}:${twoDigits(local.minute)}`;
  return messages(locale)('time.withLocal', { internationalTime, localTime });
}
