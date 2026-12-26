// Shows a MoneyAmount (shared.yaml) exactly as the backend sent it. Design §5.2 and §7.5: the
// backend calculates every price, fee and pay; the apps only display them. So nothing here
// parses the amount into a number, rounds, adds or converts: the whole part is grouped as text
// and the fraction is kept as it came (the API sends exactly the currency's decimals, ETB 2).
// String-only on purpose: Hermes' Intl and BigInt support differ between builds, and grouping
// needs neither. English and Amharic both group with "," and use "." as the decimal separator
// (the website's home-website/lib/format/money.ts shows the same "ETB 7,200.00"); one shared
// formatter for every client is a follow-up.
import type { Schema } from '@home-service/api-client';

export type MoneyAmount = Schema<'MoneyAmount'>;

const DECIMAL = /^(-?)([0-9]+)(?:\.([0-9]+))?$/;

/** "ETB 7,200.00": the currency code, then the amount with its thousands grouped. */
export function formatMoney(money: MoneyAmount): string {
  return `${money.currency} ${formatDecimal(money.amount)}`;
}

/** A decimal string with its thousands grouped; anything that is not a decimal string is shown as it came. */
export function formatDecimal(amount: string): string {
  const match = DECIMAL.exec(amount.trim());
  if (match === null) {
    return amount;
  }
  const [, sign = '', whole = '0', fraction] = match;
  let grouped = '';
  for (let end = whole.length; end > 0; end -= 3) {
    const start = Math.max(0, end - 3);
    grouped = grouped === '' ? whole.slice(start, end) : `${whole.slice(start, end)},${grouped}`;
  }
  return `${sign}${grouped}${fraction === undefined ? '' : `.${fraction}`}`;
}
