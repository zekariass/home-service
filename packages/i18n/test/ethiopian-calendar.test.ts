// Tests beyond the shared vectors, as the backend's EthiopianDateTests and EthiopianLocalTimeTests
// do: every day of the supported range against an independent oracle, every minute of the day, the
// time zone step, and the Amharic display (which the vectors do not cover).
import { describe, expect, it } from 'vitest';

import {
  dayOfWeek,
  dayPeriodOf,
  ethiopianCalendarRange,
  ethiopianDate,
  ethiopianFromGregorian,
  ethiopianLocalTime,
  ethiopianMonthLength,
  ethiopianMonthName,
  formatEthiopianDate,
  formatEthiopianDateWithGregorian,
  formatEthiopianLocalTime,
  formatTimeWithEthiopianLocalTime,
  formatTwelveHourTime,
  gregorianFromEthiopian,
  isEthiopianLeapYear,
  parseWallClockTime,
  toEthiopianLocalTime,
  wallClockAt,
  type EthiopianDate,
} from '../src/index';

const DAY = 86_400_000;

function isoOf(time: number): string {
  return new Date(time).toISOString().slice(0, 10);
}

describe('Ethiopian dates', () => {
  it('every day of the supported range agrees with ICU’s Ethiopic calendar and round-trips', () => {
    // ICU (the engine's Intl, an implementation independent of this one) is the oracle, as
    // ThreeTen-Extra is for the backend.
    const oracle = new Intl.DateTimeFormat('en-u-ca-ethiopic-nu-latn', {
      timeZone: 'UTC',
      year: 'numeric',
      month: 'numeric',
      day: 'numeric',
    });
    const first = Date.parse(`${ethiopianCalendarRange.gregorianFrom}T00:00:00Z`);
    const last = Date.parse(`${ethiopianCalendarRange.gregorianTo}T00:00:00Z`);
    let previous: EthiopianDate | undefined;
    let days = 0;
    const mismatches: string[] = [];
    for (let time = first; time <= last && mismatches.length < 10; time += DAY) {
      const gregorian = isoOf(time);
      const ethiopian = ethiopianFromGregorian(gregorian);
      const parts = oracle.formatToParts(new Date(time));
      const field = (type: string): number => Number(parts.find((p) => p.type === type)?.value);
      if (field('year') !== ethiopian.year || field('month') !== ethiopian.month || field('day') !== ethiopian.day) {
        mismatches.push(`${gregorian}: ${JSON.stringify(ethiopian)} vs ${oracle.format(new Date(time))}`);
      }
      if (gregorianFromEthiopian(ethiopian) !== gregorian) {
        mismatches.push(`${gregorian} does not round-trip`);
      }
      if (previous !== undefined) {
        const next =
          previous.day < ethiopianMonthLength(previous.year, previous.month)
            ? { year: previous.year, month: previous.month, day: previous.day + 1 }
            : previous.month < 13
              ? { year: previous.year, month: previous.month + 1, day: 1 }
              : { year: previous.year + 1, month: 1, day: 1 };
        if (JSON.stringify(next) !== JSON.stringify(ethiopian)) {
          mismatches.push(`${gregorian} does not follow ${JSON.stringify(previous)}`);
        }
      }
      previous = ethiopian;
      days += 1;
    }
    expect(mismatches).toEqual([]);
    expect(days).toBe((last - first) / DAY + 1);
    // 109,572 days through Intl take a few seconds; more than Vitest's 5-second default on a busy machine.
  }, 30_000);

  it('a year is a leap year when year mod 4 is 3, and only then has Pagume 6', () => {
    expect([2011, 2015, 2019, 2023].map(isEthiopianLeapYear)).toEqual([true, true, true, true]);
    expect([2016, 2017, 2018, 2020].map(isEthiopianLeapYear)).toEqual([false, false, false, false]);
    expect(ethiopianMonthLength(2015, 13)).toBe(6);
    expect(ethiopianMonthLength(2016, 13)).toBe(5);
    expect(ethiopianMonthLength(2016, 1)).toBe(30);
    expect(gregorianFromEthiopian(ethiopianDate(2015, 13, 6))).toBe('2023-09-11');
    expect(() => ethiopianDate(2016, 13, 6)).toThrow(/has 5 days/);
  });

  it('rejects fields that are not integers and months outside 1 to 13', () => {
    expect(() => ethiopianDate(2017, 1.5, 1)).toThrow(RangeError);
    expect(() => ethiopianDate(2017, 1, Number.NaN)).toThrow(RangeError);
    expect(() => ethiopianMonthLength(2017, 0)).toThrow(RangeError);
    expect(() => isEthiopianLeapYear(2017.5)).toThrow(RangeError);
  });

  it('parses ISO dates strictly, with the Gregorian leap-year rule', () => {
    expect(ethiopianFromGregorian('2024-02-29')).toEqual({ year: 2016, month: 6, day: 21 });
    expect(() => ethiopianFromGregorian('2026-02-29')).toThrow(/no such day/);
    expect(() => ethiopianFromGregorian('2100-02-29')).toThrow(/no such day/);
    expect(() => ethiopianFromGregorian('2026-1-01')).toThrow(/YYYY-MM-DD/);
    expect(() => ethiopianFromGregorian('2026-12-24T00:00:00Z')).toThrow(/YYYY-MM-DD/);
    expect(() => ethiopianFromGregorian('2026-13-01')).toThrow(/no such day/);
  });

  it('gives the day of the week of the Gregorian date', () => {
    expect(dayOfWeek('1970-01-01')).toBe('THURSDAY');
    expect(dayOfWeek('2026-12-24')).toBe('THURSDAY');
    expect(dayOfWeek('1900-01-01')).toBe('MONDAY');
  });
});

describe('Ethiopian local time', () => {
  it('every minute of the day is six hours behind, on a 12-hour clock', () => {
    for (let minuteOfDay = 0; minuteOfDay < 24 * 60; minuteOfDay += 1) {
      const hour = Math.floor(minuteOfDay / 60);
      const minute = minuteOfDay % 60;
      const local = toEthiopianLocalTime({ hour, minute });
      const shifted = (hour - 6 + 24) % 12;

      expect(local.hour).toBe(shifted === 0 ? 12 : shifted);
      expect(local.minute).toBe(minute);
      expect(local.dayPeriod).toBe(dayPeriodOf({ hour, minute }));
    }
  });

  it('shows "08:00" with "2:00 local time" (Plan P0.15)', () => {
    expect(formatTimeWithEthiopianLocalTime('en', '08:00')).toBe('8:00 AM (2:00 local time)');
  });

  it('accepts exactly the hour and day-period pairs some wall-clock time has', () => {
    const occurring = new Set<string>();
    for (let hour = 0; hour < 24; hour += 1) {
      const local = toEthiopianLocalTime({ hour, minute: 0 });
      occurring.add(`${local.hour} ${local.dayPeriod}`);
    }
    for (const dayPeriod of ['NIGHT', 'MORNING', 'AFTERNOON', 'EVENING'] as const) {
      for (let hour = 1; hour <= 12; hour += 1) {
        if (occurring.has(`${hour} ${dayPeriod}`)) {
          expect(ethiopianLocalTime(hour, 0, dayPeriod)).toEqual({ hour, minute: 0, dayPeriod });
        } else {
          expect(() => ethiopianLocalTime(hour, 0, dayPeriod)).toThrow(RangeError);
        }
      }
    }
  });

  it('rejects invalid wall-clock times', () => {
    expect(() => parseWallClockTime('24:00')).toThrow(RangeError);
    expect(() => parseWallClockTime('8:00')).toThrow(RangeError);
    expect(() => parseWallClockTime('08:60')).toThrow(RangeError);
    expect(() => toEthiopianLocalTime({ hour: -1, minute: 0 })).toThrow(RangeError);
    expect(() => toEthiopianLocalTime({ hour: 8.5, minute: 0 })).toThrow(RangeError);
    expect(() => ethiopianLocalTime(2, 0, 'DAWN' as never)).toThrow(RangeError);
    expect(parseWallClockTime('08:00:30.123')).toEqual({ hour: 8, minute: 0, second: 30 });
  });

  it('bounds seconds and fractions as java.time.LocalTime.parse does', () => {
    expect(parseWallClockTime('08:00:59')).toEqual({ hour: 8, minute: 0, second: 59 });
    expect(() => parseWallClockTime('08:00:60')).toThrow(RangeError);
    expect(() => toEthiopianLocalTime({ hour: 8, minute: 0, second: 60 })).toThrow(RangeError);
    // Nanoseconds: at most 9 fraction digits.
    expect(parseWallClockTime('08:00:00.123456789')).toEqual({ hour: 8, minute: 0, second: 0 });
    expect(() => parseWallClockTime('08:00:00.1234567890')).toThrow(RangeError);
    expect(() => parseWallClockTime('08:00:00.')).toThrow(RangeError);
  });
});

describe('wallClockAt: the step from a UTC instant to the market’s wall clock', () => {
  const zone = 'Africa/Addis_Ababa'; // UTC+3 all year, no daylight saving time

  it('converts an instant in Africa/Addis_Ababa, and 05:00 UTC shows as 2:00 local time', () => {
    const { date, time } = wallClockAt(new Date('2026-12-24T05:00:00Z'), zone);

    expect(date).toBe('2026-12-24');
    expect(time).toEqual({ hour: 8, minute: 0, second: 0 });
    expect(formatTimeWithEthiopianLocalTime('en', time)).toBe('8:00 AM (2:00 local time)');
    expect(formatTimeWithEthiopianLocalTime('am', time)).toBe('2:00 ጥዋት (08:00)');
  });

  it('takes the date from the zone, not from UTC, across midnight and Pagume', () => {
    const lateUtc = wallClockAt(new Date('2023-09-11T21:30:00Z'), zone);

    expect(lateUtc).toEqual({ date: '2023-09-12', time: { hour: 0, minute: 30, second: 0 } });
    expect(ethiopianFromGregorian(lateUtc.date)).toEqual({ year: 2016, month: 1, day: 1 });
    expect(formatTimeWithEthiopianLocalTime('en', lateUtc.time)).toBe('12:30 AM (6:30 local time)');
    // In UTC it is still Pagume 6, 2015.
    expect(ethiopianFromGregorian(wallClockAt(new Date('2023-09-11T21:30:00Z'), 'UTC').date)).toEqual({
      year: 2015,
      month: 13,
      day: 6,
    });
  });

  it('rejects an unknown time zone and an invalid instant', () => {
    expect(() => wallClockAt(new Date('2026-12-24T05:00:00Z'), 'Africa/Nowhere')).toThrow(RangeError);
    expect(() => wallClockAt(new Date(Number.NaN), zone)).toThrow(RangeError);
  });

  it('rejects instants whose wall-clock year could fall outside 1 to 9999, rather than dropping the era', () => {
    // The engine shows year 0 (1 BC) as "1" with an era; without the check this returned 0001-06-01.
    expect(() => wallClockAt(new Date('0000-06-01T00:00:00Z'), 'UTC')).toThrow(/outside the years 1 to 9999/);
    expect(() => wallClockAt(new Date('-000005-06-01T00:00:00Z'), 'UTC')).toThrow(RangeError);
    expect(() => wallClockAt(new Date('9999-12-31T00:00:00Z'), 'UTC')).toThrow(RangeError);
    expect(wallClockAt(new Date('0001-01-02T00:00:00Z'), 'UTC').date).toBe('0001-01-02');
    expect(wallClockAt(new Date('9999-12-30T23:59:59Z'), 'Pacific/Kiritimati').date).toBe('9999-12-31');
  });
});

describe('display text', () => {
  it('formats an Ethiopian date in English and Amharic, as the backend templates do', () => {
    expect(formatEthiopianDate('en', '2026-12-24')).toBe('Tahsas 15, 2019');
    expect(formatEthiopianDate('am', '2026-12-24')).toBe('ታኅሣሥ 15, 2019');
    expect(formatEthiopianDate('en', ethiopianDate(2015, 13, 6))).toBe('Pagumen 6, 2015');
    expect(() => formatEthiopianDate('en', { year: 2016, month: 13, day: 6 })).toThrow(RangeError);
  });

  it('puts the Gregorian date alongside', () => {
    expect(formatEthiopianDateWithGregorian('en', '2026-12-24')).toBe('Tahsas 15, 2019 (December 24, 2026)');
    // The Amharic Gregorian date is the engine's CLDR text; the backend's test also pins only the start.
    const amharic = formatEthiopianDateWithGregorian('am', '2026-12-24');
    expect(amharic.startsWith('ታኅሣሥ 15, 2019 (')).toBe(true);
    expect(amharic).toContain('2026');
  });

  it('throws a RangeError for a locale without messages', () => {
    expect(() => formatTimeWithEthiopianLocalTime('fr' as never, '08:00')).toThrow(RangeError);
    expect(() => formatEthiopianDate('fr' as never, '2026-12-24')).toThrow(RangeError);
    expect(() => ethiopianMonthName('fr' as never, 1)).toThrow(RangeError);
  });

  it('formats times in both conventions, in English and Amharic, as the backend templates do', () => {
    expect(formatTimeWithEthiopianLocalTime('en', '14:00')).toBe('2:00 PM (8:00 local time)');
    expect(formatTimeWithEthiopianLocalTime('en', '00:00')).toBe('12:00 AM (6:00 local time)');
    expect(formatTimeWithEthiopianLocalTime('en', '12:00')).toBe('12:00 PM (6:00 local time)');
    expect(formatTimeWithEthiopianLocalTime('am', '08:00')).toBe('2:00 ጥዋት (08:00)');
    expect(formatTimeWithEthiopianLocalTime('am', '00:05')).toBe('6:05 በሌሊት (00:05)');
    expect(formatTimeWithEthiopianLocalTime('am', '12:00')).toBe('6:00 ከሰዓት (12:00)');
    expect(formatTimeWithEthiopianLocalTime('am', '23:59:59')).toBe('5:59 በምሽት (23:59)');
  });

  it('formats the parts on their own', () => {
    expect(formatTwelveHourTime('en', '00:00')).toBe('12:00 AM');
    expect(formatTwelveHourTime('en', '12:00')).toBe('12:00 PM');
    expect(formatTwelveHourTime('en', '23:59:59')).toBe('11:59 PM');
    expect(formatEthiopianLocalTime('en', '08:00')).toBe('2:00 morning');
    expect(formatEthiopianLocalTime('am', '20:00')).toBe('2:00 በምሽት');
  });
});
