// The shared Ethiopian calendar test vectors, contracts/test-vectors/ethiopian-calendar.json (P0.15).
// The backend's com.homeservice.api.shared.calendar runs the same file (EthiopianCalendarVectorsTests);
// the format of each part is described in the file's own `schema` property.
import vectors from '../../../contracts/test-vectors/ethiopian-calendar.json';

import type { DayOfWeek, EthiopianDayPeriod } from '../src/index';

interface Fields {
  readonly year: number;
  readonly month: number;
  readonly day: number;
}

export interface DateConversionVector {
  readonly id: string;
  readonly gregorian: string;
  readonly ethiopian: Fields;
  readonly dayOfWeek: string;
  readonly ethiopianLeapYear: boolean;
  readonly sources: readonly string[];
}

export interface LocalTimeVector {
  readonly id: string;
  readonly wallClock: string;
  readonly local: { readonly hour: number; readonly minute: number };
  readonly dayPeriod: string;
  readonly english: string;
  readonly sources: readonly string[];
}

export const calendarVectors: {
  readonly schemaVersion: number;
  readonly supportedRange: { readonly gregorianFrom: string; readonly gregorianTo: string };
  readonly sources: readonly { readonly id: string }[];
  readonly monthNames: readonly {
    readonly month: number;
    readonly english: string;
    readonly amharic: string;
    readonly amharicStatus: string;
    readonly sources: readonly string[];
  }[];
  readonly dayPeriods: readonly {
    readonly id: string;
    readonly from: string;
    readonly before: string;
    readonly english: string;
    readonly amharic: string;
    readonly amharicStatus: string;
    readonly sources: readonly string[];
  }[];
  readonly dateConversions: readonly DateConversionVector[];
  readonly invalidEthiopianDates: readonly (Fields & { readonly reason: string })[];
  readonly outOfRangeGregorianDates: readonly string[];
  readonly localTimes: readonly LocalTimeVector[];
  readonly invalidLocalTimes: readonly {
    readonly hour: number;
    readonly minute: number;
    readonly dayPeriod: string;
    readonly reason: string;
  }[];
} = vectors;

/** The vector-file format this code reads. A new format must be consumed in full, so any other fails. */
export const SUPPORTED_SCHEMA_VERSION = 1;

if (calendarVectors.schemaVersion !== SUPPORTED_SCHEMA_VERSION) {
  throw new Error(
    `contracts/test-vectors/ethiopian-calendar.json has schemaVersion ${calendarVectors.schemaVersion}; ` +
      `these tests read version ${SUPPORTED_SCHEMA_VERSION}. Update them to the new format.`,
  );
}

/** Fails the test run, rather than passing vacuously, when a section of the file is missing or empty. */
export function section<T>(items: readonly T[] | undefined, name: string): readonly T[] {
  if (!Array.isArray(items) || items.length === 0) {
    throw new Error(`Test-vector section '${name}' is missing or empty`);
  }
  return items;
}

export function asDayPeriod(id: string): EthiopianDayPeriod {
  return id as EthiopianDayPeriod;
}

export function asDayOfWeek(name: string): DayOfWeek {
  return name as DayOfWeek;
}
