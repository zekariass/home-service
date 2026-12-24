// What the calendar code does when the engine's Intl.DateTimeFormat answers badly, as Hermes may
// (https://github.com/zekariass/home-service/issues/45). Intl.DateTimeFormat is replaced by a stub
// for each test. The code caches one formatter per time zone and per locale, so each test uses its
// own made-up zone, and this file (Vitest isolates files) is the only one that creates the 'en'
// Gregorian date formatter under a stub.
import { afterEach, describe, expect, it } from 'vitest';

import { formatEthiopianDateWithGregorian, wallClockAt } from '../src/index';

const original = Intl.DateTimeFormat;

function stubEngine(answer: { readonly parts?: readonly Intl.DateTimeFormatPart[]; readonly text?: string }): void {
  const fake = function DateTimeFormat() {
    return { formatToParts: () => answer.parts ?? [], format: () => answer.text ?? '' };
  };
  Object.defineProperty(Intl, 'DateTimeFormat', { value: fake, configurable: true, writable: true });
}

afterEach(() => {
  Object.defineProperty(Intl, 'DateTimeFormat', { value: original, configurable: true, writable: true });
});

/** The parts en-US gives: "12/24/2026, 08:00:00". */
function parts(fields: {
  readonly year?: string;
  readonly month?: string;
  readonly day?: string;
  readonly hour?: string;
  readonly minute?: string;
  readonly second?: string;
}): Intl.DateTimeFormatPart[] {
  const { year = '2026', month = '12', day = '24', hour = '08', minute = '00', second = '00' } = fields;
  return [
    { type: 'month', value: month },
    { type: 'literal', value: '/' },
    { type: 'day', value: day },
    { type: 'literal', value: '/' },
    { type: 'year', value: year },
    { type: 'literal', value: ', ' },
    { type: 'hour', value: hour },
    { type: 'literal', value: ':' },
    { type: 'minute', value: minute },
    { type: 'literal', value: ':' },
    { type: 'second', value: second },
  ];
}

// 08:00 in a UTC+3 zone.
const instant = new Date('2026-12-24T05:00:00Z');

describe('wallClockAt checks the engine’s answer', () => {
  it('accepts a correct answer', () => {
    stubEngine({ parts: parts({}) });

    expect(wallClockAt(instant, 'Stub/Correct')).toEqual({
      date: '2026-12-24',
      time: { hour: 8, minute: 0, second: 0 },
    });
  });

  it('reads an hour of 24 as midnight of the same date', () => {
    stubEngine({ parts: parts({ day: '25', hour: '24', minute: '30' }) });

    expect(wallClockAt(new Date('2026-12-24T21:30:00Z'), 'Stub/Hour24')).toEqual({
      date: '2026-12-25',
      time: { hour: 0, minute: 30, second: 0 },
    });
  });

  it('rejects a part that is not Latin digits', () => {
    stubEngine({ parts: parts({ hour: 'NaN' }) });
    expect(() => wallClockAt(instant, 'Stub/NotANumber')).toThrow(/Stub\/NotANumber: the engine gave hour \["NaN"\]/);

    stubEngine({ parts: parts({ hour: '٠٨' }) });
    expect(() => wallClockAt(instant, 'Stub/ArabicDigits')).toThrow(RangeError);
  });

  it('rejects a missing or a repeated part', () => {
    stubEngine({ parts: parts({}).filter((p) => p.type !== 'second') });
    expect(() => wallClockAt(instant, 'Stub/Missing')).toThrow(/the engine gave second \[\]/);

    stubEngine({ parts: [...parts({}), { type: 'day', value: '25' }] });
    expect(() => wallClockAt(instant, 'Stub/Repeated')).toThrow(/the engine gave day/);
  });

  it('rejects a date or time that does not exist', () => {
    stubEngine({ parts: parts({ month: '13' }) });
    expect(() => wallClockAt(instant, 'Stub/Month13')).toThrow(/no such day/);

    stubEngine({ parts: parts({ minute: '60' }) });
    expect(() => wallClockAt(instant, 'Stub/Minute60')).toThrow(RangeError);
  });

  it('rejects mislabelled parts that put the wall clock more than 18 hours from the instant', () => {
    // Month and day swapped: 11 June (06/11) read as 6 November.
    stubEngine({ parts: parts({ month: '11', day: '06' }) });
    expect(() => wallClockAt(new Date('2026-06-11T05:00:00Z'), 'Stub/DayMonthSwapped')).toThrow(/more than 18 hours/);

    // A two-digit year read as the year 26.
    stubEngine({ parts: parts({ year: '26' }) });
    expect(() => wallClockAt(instant, 'Stub/ShortYear')).toThrow(/more than 18 hours/);
  });
});

describe('formatEthiopianDateWithGregorian', () => {
  it('replaces the no-break spaces CLDR puts in dates, so the text stays SMS-safe', () => {
    stubEngine({ text: 'December\u00a024,\u202f2026' });

    expect(formatEthiopianDateWithGregorian('en', '2026-12-24')).toBe('Tahsas 15, 2019 (December 24, 2026)');
  });
});
