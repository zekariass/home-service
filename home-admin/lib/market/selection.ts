/** Cookie holding the market the staff member works in; its code goes out as X-Market. */
export const MARKET_COOKIE = "hs-admin-market";

/**
 * The market to act in: the remembered one if it is still an active market, otherwise the first
 * active market (the API lists them ordered by code), or null when there is none.
 */
export function resolveSelectedMarket(markets: readonly { readonly code: string }[], remembered: string | undefined): string | null {
  if (remembered !== undefined && markets.some((market) => market.code === remembered)) return remembered;
  return markets[0]?.code ?? null;
}

/**
 * The market chosen in the switcher, accepted only if it is one of the active markets, so a
 * tampered form value never reaches the X-Market header.
 */
export function chosenMarket(markets: readonly { readonly code: string }[], value: FormDataEntryValue | null): string | null {
  return typeof value === "string" && markets.some((market) => market.code === value) ? value : null;
}
