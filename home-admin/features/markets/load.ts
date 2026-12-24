import type { ApiClient, Market } from "@/lib/api/client";

export type MarketsState =
  | { readonly kind: "unconfigured" }
  | { readonly kind: "loaded"; readonly markets: readonly Market[] }
  | { readonly kind: "failed"; readonly correlationId: string | null };

/** Loads the Markets page's data: GET /api/v1/markets, through the client of the selected market. */
export async function loadMarkets(client: ApiClient | null): Promise<MarketsState> {
  if (client === null) return { kind: "unconfigured" };
  const result = await client.listMarkets();
  return result.ok ? { kind: "loaded", markets: result.data.items } : { kind: "failed", correlationId: result.correlationId };
}
