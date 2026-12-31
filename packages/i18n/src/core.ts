// What every entry exports, whatever namespaces it bundles: the languages and the Ethiopian
// calendar. The entries are index.ts (the shared namespaces only) and one per app,
// for example website.ts; each adds its own catalogue's createTranslator and types.
export { locales, type Locale } from './generated/locales';
export { isLocale, type MessageValues } from './translator';

// Ethiopian calendar and Ethiopian local time (P0.15, Design §13.2).
export {
  dayOfWeek,
  dayPeriodOf,
  ethiopianCalendarRange,
  ethiopianDate,
  ethiopianDayPeriods,
  ethiopianFromGregorian,
  ethiopianLocalTime,
  ethiopianMonthLength,
  gregorianFromEthiopian,
  isEthiopianLeapYear,
  parseWallClockTime,
  toEthiopianLocalTime,
  toWallClockTime,
  wallClockAt,
  type DayOfWeek,
  type EthiopianDate,
  type EthiopianDayPeriod,
  type EthiopianLocalTime,
  type IsoDate,
  type WallClockTime,
} from './calendar';
export {
  ethiopianDayPeriodName,
  ethiopianMonthName,
  formatEthiopianDate,
  formatEthiopianDateWithGregorian,
  formatEthiopianLocalTime,
  formatTimeWithEthiopianLocalTime,
  formatTwelveHourTime,
} from './calendar-format';
