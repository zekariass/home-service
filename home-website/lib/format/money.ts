import type { Locale } from "@home-service/i18n/website";

/** A MoneyAmount from the API (shared.yaml): a decimal string with the currency's exponent, and its currency. */
export interface MoneyAmount {
  readonly amount: string;
  readonly currency: string;
}

const DECIMAL = /^(-?)([0-9]+)(?:\.([0-9]+))?$/;

/*
 * Shows an amount exactly as the backend sent it (Design §5.2: "the backend calculates every
 * price; clients only display it"). The decimal string is never parsed into a floating-point
 * number: the whole part is grouped through BigInt, which is exact, and the fraction is kept as
 * it came (the API already sends exactly the currency's decimals: ETB 2, UGX 0). Nothing here
 * rounds, adds or calculates. The same rule as Admin's home-admin/features/catalogue/money.ts;
 * one shared formatter for every client is a follow-up.
 */

/** "ETB 7,200.00": the currency code, then the amount in the locale's grouping and decimal separator. */
export function formatMoney(locale: Locale, money: MoneyAmount): string {
  return `${money.currency} ${formatDecimal(locale, money.amount)}`;
}

/** A decimal string in the locale's grouping; a value that is not a decimal string is shown as it came. */
export function formatDecimal(locale: Locale, amount: string): string {
  const match = DECIMAL.exec(amount.trim());
  if (match === null) return amount;
  const [, sign, whole = "0", fraction] = match;
  const grouped = new Intl.NumberFormat(locale, { useGrouping: true, maximumFractionDigits: 0 }).format(BigInt(whole));
  const prefix = sign === "-" ? "-" : "";
  if (fraction === undefined) return `${prefix}${grouped}`;
  const decimalSeparator = new Intl.NumberFormat(locale).formatToParts(1.5).find((part) => part.type === "decimal")?.value ?? ".";
  return `${prefix}${grouped}${decimalSeparator}${fraction}`;
}
