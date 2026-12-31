import type { Locale } from "@home-service/i18n/admin";

/** A MoneyAmount from the API (shared.yaml): a decimal string with the currency's exponent, and its currency. */
export interface MoneyAmount {
  readonly amount: string;
  readonly currency: string;
}

const DECIMAL = /^(-?)([0-9]+)(?:\.([0-9]+))?$/;

/**
 * Shows an amount the backend sent, exactly as sent: the digits of its decimal string with the
 * locale's grouping and decimal separator, and the currency code before it ("ETB 7,200.00").
 * The string is never parsed into a floating-point number: the integer part is grouped through
 * BigInt, which is exact, and the fraction is kept as it came (the API already gives exactly the
 * currency's decimals, ETB 2 and UGX 0). The client never rounds or calculates (Design §5.2,
 * Handoff "Price breakdown"). An amount that is not a decimal string is shown as it came.
 *
 * No shared money formatter exists yet in packages/i18n or packages/forms; moving this one there
 * is a follow-up (the website and the apps need the same).
 */
export function formatMoney(locale: Locale, money: MoneyAmount): string {
  return `${money.currency} ${formatDecimal(locale, money.amount)}`;
}

/** A decimal string (signed or not) in the locale's digits grouping, without a currency. */
export function formatDecimal(locale: Locale, amount: string): string {
  const match = DECIMAL.exec(amount.trim());
  if (match === null) return amount;
  const [, sign, whole, fraction] = match;
  const format = new Intl.NumberFormat(locale, { useGrouping: true, maximumFractionDigits: 0 });
  const grouped = format.format(BigInt(whole));
  if (fraction === undefined) return `${sign === "-" ? "-" : ""}${grouped}`;
  const decimalSeparator = new Intl.NumberFormat(locale).formatToParts(1.5).find((part) => part.type === "decimal")?.value ?? ".";
  // "-0.00" stays signed: the backend sent a negative line (a discount), and it is shown as such.
  return `${sign === "-" ? "-" : ""}${grouped}${decimalSeparator}${fraction}`;
}
