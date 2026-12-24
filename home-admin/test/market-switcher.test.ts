import { describe, expect, it, vi } from "vitest";

import { correlationIdFrom, createApiClient } from "@/lib/api/client";
import { apiBaseUrl } from "@/lib/api/config";
import { chosenMarket, resolveSelectedMarket } from "@/lib/market/selection";

const markets = [{ code: "ET" }, { code: "UG" }];
const marketList = { items: [] };

function fakeFetch() {
  return vi.fn<typeof fetch>(
    async () => new Response(JSON.stringify(marketList), { status: 200, headers: { "Content-Type": "application/json" } }),
  );
}

describe("market switcher", () => {
  it("sends the selected market as the X-Market header", async () => {
    const fetch = fakeFetch();
    const selected = chosenMarket(markets, "UG");
    expect(selected).toBe("UG");
    await createApiClient({ baseUrl: "http://api.test/", market: selected, fetch }).listMarkets();
    expect(fetch).toHaveBeenCalledOnce();
    const [url, init] = fetch.mock.calls[0]!;
    expect(url).toBe("http://api.test/api/v1/markets");
    expect(new Headers(init?.headers).get("X-Market")).toBe("UG");
  });

  it("sends no X-Market header for platform-wide reference data", async () => {
    const fetch = fakeFetch();
    await createApiClient({ baseUrl: "http://api.test", market: null, fetch }).listMarkets();
    expect(new Headers(fetch.mock.calls[0]![1]?.headers).has("X-Market")).toBe(false);
  });

  it("accepts only an active market from the form, so a tampered value never becomes X-Market", () => {
    expect(chosenMarket(markets, "KE")).toBeNull();
    expect(chosenMarket(markets, "ET\r\nX-Other: 1")).toBeNull();
    expect(chosenMarket(markets, null)).toBeNull();
    expect(() => createApiClient({ baseUrl: "http://api.test", market: "et" })).toThrow(/market code/);
  });

  it("keeps the remembered market while it is active, otherwise falls back to the first one", () => {
    expect(resolveSelectedMarket(markets, "UG")).toBe("UG");
    expect(resolveSelectedMarket(markets, "KE")).toBe("ET");
    expect(resolveSelectedMarket(markets, undefined)).toBe("ET");
    expect(resolveSelectedMarket([], "ET")).toBeNull();
  });
});

describe("API base URL", () => {
  it("comes from HOME_SERVICE_API_BASE_URL, with a local default only in a development build", () => {
    expect(apiBaseUrl({ HOME_SERVICE_API_BASE_URL: "http://127.0.0.1:4010" }, false)).toBe("http://127.0.0.1:4010");
    expect(apiBaseUrl({}, true)).toBe("http://localhost:8080");
    expect(apiBaseUrl({}, false)).toBeNull();
  });

  it("decides development from the build, not from a NODE_ENV set at run time", () => {
    // Under Vitest the build is not a development build; a run-time NODE_ENV in the environment
    // object must not turn the local default on (the same rule as the development sign-in).
    expect(apiBaseUrl({ NODE_ENV: "development" })).toBeNull();
  });
});

describe("correlation ID shown as the error reference", () => {
  const withHeader = (value: string) => ({ headers: new Headers({ "X-Correlation-Id": value }) });

  it("passes on an ID in the contract's format", () => {
    expect(correlationIdFrom(withHeader("0f3c2a9e-5b7d-4c1e-9a2b-7d6e5f4c3b2a"))).toBe("0f3c2a9e-5b7d-4c1e-9a2b-7d6e5f4c3b2a");
  });

  it("drops a missing, overlong or malformed one instead of showing it", () => {
    expect(correlationIdFrom({ headers: new Headers() })).toBeNull();
    expect(correlationIdFrom(withHeader("a".repeat(65)))).toBeNull();
    expect(correlationIdFrom(withHeader("<script>alert(1)</script>"))).toBeNull();
    expect(correlationIdFrom(withHeader("id with spaces"))).toBeNull();
  });
});
