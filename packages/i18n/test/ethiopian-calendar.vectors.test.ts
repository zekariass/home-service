// Runs the shared vectors in contracts/test-vectors/ethiopian-calendar.json, test for test as the
// backend's EthiopianCalendarVectorsTests does. Its ThreeTen-Extra oracle test is Java-only; the
// independent oracle here is the engine's ICU Ethiopic calendar (ethiopian-calendar.test.ts).
import { describe, expect, it } from 'vitest';

import {
  dayOfWeek,
  dayPeriodOf,
  ethiopianCalendarRange,
  ethiopianDate,
  ethiopianDayPeriodName,
  ethiopianDayPeriods,
  ethiopianFromGregorian,
  ethiopianLocalTime,
  ethiopianMonthName,
  formatTimeWithEthiopianLocalTime,
  gregorianFromEthiopian,
  isEthiopianLeapYear,
  toEthiopianLocalTime,
} from '../src/index';

import {
  asDayOfWeek,
  asDayPeriod,
  calendarVectors as vectors,
  section,
  SUPPORTED_SCHEMA_VERSION,
} from './ethiopian-calendar-vectors';

const dateConversions = section(vectors.dateConversions, 'dateConversions');
const localTimes = section(vectors.localTimes, 'localTimes');
const invalidEthiopianDates = section(vectors.invalidEthiopianDates, 'invalidEthiopianDates');
const invalidLocalTimes = section(vectors.invalidLocalTimes, 'invalidLocalTimes');
const outOfRangeGregorianDates = section(vectors.outOfRangeGregorianDates, 'outOfRangeGregorianDates');
const monthNames = section(vectors.monthNames, 'monthNames');
const dayPeriods = section(vectors.dayPeriods, 'dayPeriods');

describe('shared vectors: dateConversions', () => {
  it.each(dateConversions.map((v) => [v.id, v] as const))('%s: Gregorian converts to the Ethiopian date', (_, v) => {
    const actual = ethiopianFromGregorian(v.gregorian);

    expect(actual).toEqual(v.ethiopian);
    expect(isEthiopianLeapYear(actual.year)).toBe(v.ethiopianLeapYear);
    expect(dayOfWeek(v.gregorian)).toBe(asDayOfWeek(v.dayOfWeek));
  });

  it.each(dateConversions.map((v) => [v.id, v] as const))('%s: Ethiopian converts to the Gregorian date', (_, v) => {
    const { year, month, day } = v.ethiopian;

    expect(gregorianFromEthiopian(ethiopianDate(year, month, day))).toBe(v.gregorian);
  });
});

describe('shared vectors: invalidEthiopianDates', () => {
  it.each(invalidEthiopianDates.map((v) => [v.reason, v] as const))('rejects: %s', (_, v) => {
    expect(() => ethiopianDate(v.year, v.month, v.day)).toThrow(RangeError);
    expect(() => gregorianFromEthiopian(v)).toThrow(RangeError);
  });
});

describe('shared vectors: outOfRangeGregorianDates', () => {
  it.each(outOfRangeGregorianDates)('rejects %s', (date) => {
    expect(() => ethiopianFromGregorian(date)).toThrow(RangeError);
  });

  it('supportedRange matches the implementation', () => {
    expect(ethiopianCalendarRange).toEqual(vectors.supportedRange);
  });
});

describe('shared vectors: localTimes', () => {
  it.each(localTimes.map((v) => [v.id, v] as const))('%s: the wall-clock time converts to the local time', (_, v) => {
    expect(toEthiopianLocalTime(v.wallClock)).toEqual(
      ethiopianLocalTime(v.local.hour, v.local.minute, asDayPeriod(v.dayPeriod)),
    );
  });

  it.each(localTimes.map((v) => [v.id, v] as const))('%s: the English display text', (_, v) => {
    expect(formatTimeWithEthiopianLocalTime('en', v.wallClock)).toBe(v.english);
  });
});

describe('shared vectors: invalidLocalTimes', () => {
  it.each(invalidLocalTimes.map((v) => [`${v.hour}:${v.minute} ${v.dayPeriod}: ${v.reason}`, v] as const))(
    'rejects %s',
    (_, v) => {
      expect(() => ethiopianLocalTime(v.hour, v.minute, asDayPeriod(v.dayPeriod))).toThrow(RangeError);
    },
  );
});

describe('shared vectors: monthNames', () => {
  it('the calendar messages have exactly the vectors month names, in English and Amharic', () => {
    expect(monthNames.map((m) => m.month)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13]);
    for (const month of monthNames) {
      expect(ethiopianMonthName('en', month.month)).toBe(month.english);
      expect(ethiopianMonthName('am', month.month)).toBe(month.amharic);
    }
  });
});

describe('shared vectors: dayPeriods', () => {
  it('the boundaries and the names match the vectors', () => {
    expect(dayPeriods.map((p) => p.id).sort()).toEqual([...ethiopianDayPeriods].sort());
    for (const period of dayPeriods) {
      const id = asDayPeriod(period.id);
      const [beforeHour, beforeMinute] = period.before.split(':').map(Number) as [number, number];
      const lastMinute = (beforeHour * 60 + beforeMinute + 24 * 60 - 1) % (24 * 60);

      expect(dayPeriodOf(period.from), `from ${period.from}`).toBe(id);
      expect(dayPeriodOf({ hour: Math.floor(lastMinute / 60), minute: lastMinute % 60 }), `before ${period.before}`).toBe(
        id,
      );
      expect(ethiopianDayPeriodName('en', id)).toBe(period.english);
      expect(ethiopianDayPeriodName('am', id)).toBe(period.amharic);
    }
  });
});

describe('shared vectors: the file itself', () => {
  it('has the schema version these tests read', () => {
    expect(vectors.schemaVersion).toBe(SUPPORTED_SCHEMA_VERSION);
  });

  it('every cited source is declared', () => {
    const declared = new Set(section(vectors.sources, 'sources').map((s) => s.id));
    for (const vector of [...dateConversions, ...localTimes, ...monthNames, ...dayPeriods]) {
      expect(vector.sources.length, JSON.stringify(vector)).toBeGreaterThan(0);
      for (const id of vector.sources) {
        expect(declared, `${id} is declared`).toContain(id);
      }
    }
  });

  it('the Amharic names the vectors mark needs-review are marked needs-review in the messages', async () => {
    const { default: needsReview } = await import('../needs-review/am/calendar.json');
    for (const month of monthNames) {
      expect(month.amharicStatus).toBe('needs-review');
      expect(needsReview).toContain(`month.${month.month}`);
    }
    for (const period of dayPeriods) {
      expect(period.amharicStatus).toBe('needs-review');
      expect(needsReview).toContain(`dayPeriod.${period.id.toLowerCase()}`);
    }
  });
});
