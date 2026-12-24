import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";

import { MarketsLoading, MarketsView } from "@/features/markets/MarketsView";
import { loadMarkets } from "@/features/markets/load";
import type { ApiClient, Market } from "@/lib/api/client";

// The contract's example market (markets.yaml).
const ethiopia: Market = {
  code: "ET",
  name: "Ethiopia",
  defaultCurrency: { code: "ETB", exponent: 2, name: "Ethiopian Birr" },
  languages: [
    { code: "am", name: "Amharic", script: "Ethi" },
    { code: "en", name: "English", script: "Latn" },
  ],
  timeZone: "Africa/Addis_Ababa",
};

function client(result: Awaited<ReturnType<ApiClient["listMarkets"]>>): ApiClient {
  return { listMarkets: vi.fn(async () => result) };
}

async function render(api: ApiClient | null, locale: "en" | "am" = "en") {
  return renderToStaticMarkup(<MarketsView locale={locale} state={await loadMarkets(api)} />);
}

describe("Markets page", () => {
  it("lists the markets the API returns", async () => {
    const html = await render(client({ ok: true, data: { items: [ethiopia] } }));
    expect(html).toContain("<h1");
    expect(html).toContain("Markets");
    expect(html).toContain("Ethiopia");
    expect(html).toContain("ETB · 2 decimals");
    expect(html).toContain("Amharic and English");
    expect(html).toContain("Africa/Addis_Ababa");
    expect(html.match(/<tr /g)).toHaveLength(2); // the head row and one market
  });

  it("shows translated names in Amharic", async () => {
    const html = await render(client({ ok: true, data: { items: [ethiopia] } }), "am");
    expect(html).toContain("ገበያዎች");
    expect(html).toContain("ኢትዮጵያ");
    expect(html).toContain("ETB · 2 የአስርዮሽ ቦታዎች");
  });

  it("falls back to the API's reference name for a market it has no translation for", async () => {
    const html = await render(client({ ok: true, data: { items: [{ ...ethiopia, code: "KE", name: "Kenya" }] } }), "am");
    expect(html).toContain("Kenya");
  });

  it("shows the empty state when no market is active", async () => {
    const html = await render(client({ ok: true, data: { items: [] } }));
    expect(html).toContain("No active markets");
    expect(html).not.toContain("<table");
  });

  it("shows the error state with a retry and the correlation ID as reference", async () => {
    const html = await render(client({ ok: false, status: 500, correlationId: "4f1c2a9e-correlation" }));
    expect(html).toContain('role="alert"');
    expect(html).toContain("We could not load the markets");
    expect(html).toContain("Try again");
    expect(html).toContain("Error reference 4f1c2a9e-correlation");
    expect(html).not.toContain("<table");
  });

  it("shows the error state without a reference when the API cannot be reached", async () => {
    const html = await render(client({ ok: false, status: null, correlationId: null }));
    expect(html).toContain("We could not load the markets");
    expect(html).not.toContain("Error reference");
  });

  it("shows a configuration error when the API base URL is not set", async () => {
    const html = await render(null);
    expect(html).toContain("The API address is not configured");
  });

  it("shows a loading skeleton in the table's layout", () => {
    const html = renderToStaticMarkup(<MarketsLoading locale="en" />);
    expect(html).toContain('role="status"');
    expect(html).toContain('aria-label="Loading markets"');
  });
});
