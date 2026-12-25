// Phone numbers at sign-in: the number the provider types, in the market's country, made into
// E.164 (identity.yaml `PhoneNumber`), and the masked form screens show. A phone number is
// personal data: never logged, never put in an error, a cache entry or a URL.

/**
 * The ITU-T E.164 country calling code of each market (Ethiopia +251, Uganda +256). Public
 * numbering facts, not business rules.
 * FOLLOW-UP (markets, carried from P1.M1): the Market contract (markets.yaml) has no calling code yet; when it does,
 * this table goes and the market's own value is used.
 */
const CALLING_CODES: Readonly<Record<string, string>> = { ET: '251', UG: '256' };

export function callingCodeOf(market: string | undefined): string | undefined {
  return market === undefined ? undefined : CALLING_CODES[market];
}

const E164 = /^\+[1-9][0-9]{7,14}$/;

/**
 * The typed number as E.164, or undefined when it cannot be one. The provider may type the
 * national number with or without its leading 0 (`0911…` or `911…`), or the full international
 * number (`+251…` or `00251…`). Whether the number is valid for the market's numbering plan and
 * can receive the code is the server's check (400).
 */
export function toE164(input: string, callingCode: string): string | undefined {
  const compact = input.replace(/[\s\-().]/g, '');
  let candidate: string;
  if (compact.startsWith('+')) {
    candidate = compact;
  } else if (compact.startsWith('00')) {
    candidate = `+${compact.slice(2)}`;
  } else {
    if (!/^[0-9]+$/.test(compact)) {
      return undefined;
    }
    candidate = `+${callingCode}${compact.replace(/^0/, '')}`;
  }
  return E164.test(candidate) ? candidate : undefined;
}

/** The mask character of hidden digits. Figtree has a glyph for it (font-coverage.test.ts). */
export const MASK = '\u2022';

/**
 * The number with all but its last three digits hidden, as the Figma OTP frame shows it, for
 * example `+251 ••• ••• 012`. The country code stays, so the provider recognises the format.
 */
export function maskPhone(e164: string): string {
  const known = Object.values(CALLING_CODES).find((code) => e164.startsWith(`+${code}`));
  const prefix = known === undefined ? e164.slice(0, 4) : `+${known}`;
  const national = e164.slice(prefix.length);
  const visible = national.slice(-3);
  const hidden = national.length - visible.length;
  const groups: string[] = [];
  for (let index = 0; index < hidden; index += 3) {
    groups.push(MASK.repeat(Math.min(3, hidden - index)));
  }
  return [prefix, ...groups, visible].join(' ');
}
