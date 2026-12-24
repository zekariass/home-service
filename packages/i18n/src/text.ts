// Small text helpers shared by calendar.ts and calendar-format.ts. Internal: index.ts does not
// export them.

/** Two digits, for minutes and the 24-hour clock. */
export function twoDigits(value: number): string {
  return value < 10 ? `0${value}` : String(value);
}

/**
 * CLDR puts no-break spaces (U+202F, U+00A0) in some formats. They are replaced, as the backend
 * does, so a text copied into an SMS stays in the GSM 7-bit alphabet.
 */
export function plainSpaces(text: string): string {
  return text.replace(/[\u202f\u00a0]/g, ' ');
}
