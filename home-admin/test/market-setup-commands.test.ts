import { describe, expect, it, vi } from "vitest";

import { approvalBlock, goLiveRequestBlock, marketSetupAbilities, PERMISSIONS, settingsDecisionBlock, unmetItems } from "@/features/market-setup/access";
import { createMarketSetupApi, type MarketSetupApi } from "@/features/market-setup/api";
import * as commands from "@/features/market-setup/commands";
import { allGoLiveRequests } from "@/features/market-setup/load";

import { CODE, FINGERPRINT_NOW, FINGERPRINT_REQUESTED, incompletePack, KEY, market, pack, REQUEST_ID, request, VERSION_ID } from "./market-setup-fixtures";

const form = (values: Record<string, string | readonly string[]>) => {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) for (const item of typeof value === "string" ? [value] : value) data.append(name, item);
  return data;
};

const ok = <T>(data: T) => ({ ok: true as const, data, correlationId: null });

/** A client whose every method fails the test unless the test gives it. */
function fakeApi(methods: Partial<MarketSetupApi>): MarketSetupApi {
  return new Proxy(methods as MarketSetupApi, {
    get: (target, name: string) => target[name as keyof MarketSetupApi] ?? (() => Promise.reject(new Error(`unexpected call ${name}`))),
  });
}

describe("The owner's decision", () => {
  it("sends the fingerprint of the Market Pack the review page showed, with the request's lockVersion", async () => {
    const decideGoLiveRequest = vi.fn(async () => ok(request({ status: "APPROVED" })));
    const result = await commands.decideGoLiveRequest(
      fakeApi({ decideGoLiveRequest }),
      form({ market: CODE, idempotencyKey: KEY, requestId: REQUEST_ID, lockVersion: "4", decision: "APPROVE", reviewedFingerprint: FINGERPRINT_NOW }),
    );
    expect(result.outcome.status).toBe("done");
    expect(decideGoLiveRequest).toHaveBeenCalledWith(CODE, REQUEST_ID, { lockVersion: 4, decision: "APPROVE", reviewedFingerprint: FINGERPRINT_NOW }, KEY);
  });

  it("sends no approval without a reviewed fingerprint", async () => {
    const result = await commands.decideGoLiveRequest(fakeApi({}), form({ market: CODE, idempotencyKey: KEY, requestId: REQUEST_ID, lockVersion: "4", decision: "APPROVE" }));
    expect(result.outcome).toMatchObject({ status: "failed", kind: "invalidForm" });
  });

  it("needs a reason to reject", async () => {
    const result = await commands.decideGoLiveRequest(fakeApi({}), form({ market: CODE, idempotencyKey: KEY, requestId: REQUEST_ID, lockVersion: "4", decision: "REJECT" }));
    expect(result.outcome).toMatchObject({ status: "failed", kind: "invalidForm", errors: [{ pointer: "/reason", code: "required" }] });
  });

  it("turns 409 go-live-request-stale into its own outcome", async () => {
    const decideGoLiveRequest = vi.fn(async () => ({
      ok: false as const,
      problem: { status: 409, type: "urn:home-service:problem:go-live-request-stale", errors: [], items: [] },
      correlationId: "corr-1",
    }));
    const result = await commands.decideGoLiveRequest(
      fakeApi({ decideGoLiveRequest }),
      form({ market: CODE, idempotencyKey: KEY, requestId: REQUEST_ID, lockVersion: "4", decision: "APPROVE", reviewedFingerprint: FINGERPRINT_NOW }),
    );
    expect(result.outcome).toMatchObject({ status: "failed", kind: "goLiveStale", correlationId: "corr-1" });
  });
});

describe("Go-live guards the screen shows", () => {
  it("blocks the request while an item is not done, and names the items", () => {
    const abilities = marketSetupAbilities([PERMISSIONS.viewSetup, PERMISSIONS.requestGoLive]);
    expect(goLiveRequestBlock(market(), incompletePack(), abilities)).toBe("incomplete");
    expect(unmetItems(incompletePack()).map((item) => item.code)).toEqual(["COVERAGE_ZONES", "LEGAL_ENTITY"]);
    expect(goLiveRequestBlock(market(), pack(), abilities)).toBeNull();
    expect(goLiveRequestBlock(market({ pendingGoLiveRequestId: REQUEST_ID }), pack(), abilities)).toBe("pending");
    expect(goLiveRequestBlock(market({ status: "LIVE" }), pack(), abilities)).toBe("live");
  });

  it("blocks approval of an incomplete pack, or of one that differs from the request", () => {
    expect(approvalBlock(request(), pack())).toBeNull();
    expect(approvalBlock(request({ packFingerprint: FINGERPRINT_REQUESTED }), pack())).toBe("stale");
    expect(approvalBlock(request(), incompletePack())).toBe("packIncomplete");
  });

  it("never lets a maker decide their own settings version", () => {
    const checker = { permissions: [PERMISSIONS.viewSetup, PERMISSIONS.approveSettings], staffId: null, madeVersionIds: [] };
    const version = { status: "PENDING_APPROVAL" as const, versionId: VERSION_ID };
    expect(settingsDecisionBlock(version, checker)).toBeNull();
    expect(settingsDecisionBlock(version, { ...checker, madeVersionIds: [VERSION_ID] })).toBe("maker");
    expect(settingsDecisionBlock({ ...version, submittedBy: "u-1" }, { ...checker, staffId: "u-1" })).toBe("maker");
    expect(settingsDecisionBlock(version, { ...checker, permissions: [PERMISSIONS.viewSetup] })).toBe("noPermission");
  });
});

describe("Settings drafts", () => {
  const draft = (content: unknown) => form({ market: CODE, idempotencyKey: KEY, section: "payments", versionId: "", content: JSON.stringify(content) });

  it("refuses a secret name outside the market's namespace before sending anything", async () => {
    const createDraft = vi.fn();
    const result = await commands.saveSettingsDraft(
      fakeApi({ createDraft }),
      draft({ section: "payments", feeTreatment: "ABSORBED", methods: [], gateways: [{ code: "g", adapter: "fake", enabled: true, credentials: { secretName: "markets/xb/payments/key" } }] }),
    );
    expect(createDraft).not.toHaveBeenCalled();
    expect(result.outcome).toMatchObject({ status: "failed", kind: "invalidForm", errors: [{ pointer: "/content/gateways/0/credentials/secretName", code: "secret_outside_market" }] });
  });

  it("refuses content of another section", async () => {
    const result = await commands.saveSettingsDraft(fakeApi({}), draft({ section: "tax" }));
    expect(result.outcome).toMatchObject({ status: "failed", errors: [{ pointer: "/content/section", code: "section_mismatch" }] });
  });

  it("creates the draft with the action's Idempotency-Key and opens its page", async () => {
    const createDraft = vi.fn(async () => ok({ versionId: VERSION_ID }));
    const content = { section: "payments", feeTreatment: "ABSORBED", methods: [], gateways: [] };
    const result = await commands.saveSettingsDraft(fakeApi({ createDraft } as unknown as Partial<MarketSetupApi>), draft(content));
    expect(createDraft).toHaveBeenCalledWith(CODE, "payments", { content }, KEY);
    expect(result).toMatchObject({ madeVersionId: VERSION_ID, redirectTo: `/market-setup/${CODE}/settings/payments/${VERSION_ID}` });
  });
});

describe("Coverage zones", () => {
  const zone = (boundary: string) => form({ market: CODE, idempotencyKey: KEY, cityId: "01a2d5a0-0000-7000-8000-00000000e101", name: "Zone A (illustrative)", boundary, marketLanguages: "en" });

  it("refuses a boundary that is not a GeoJSON Polygon or MultiPolygon as invalid_geometry", async () => {
    const result = await commands.saveZone(fakeApi({}), zone(JSON.stringify({ type: "Point", coordinates: [1, 2] })));
    expect(result.outcome).toMatchObject({ status: "failed", errors: [{ pointer: "/boundary", code: "invalid_geometry" }] });
  });

  it("passes the API's 422 geometry problems to the form", async () => {
    const createZone = vi.fn(async () => ({
      ok: false as const,
      problem: { status: 422, type: null, errors: [{ pointer: "/boundary", code: "crosses_antimeridian" }], items: [] },
      correlationId: null,
    }));
    const boundary = { type: "Polygon", coordinates: [[[179, 0], [-179, 0], [-179, 1], [179, 0]]] };
    const result = await commands.saveZone(fakeApi({ createZone }), zone(JSON.stringify(boundary)));
    expect(createZone).toHaveBeenCalledWith(CODE, expect.objectContaining({ boundary, illustrative: false, active: false }), KEY);
    expect(result.outcome).toMatchObject({ status: "failed", kind: "invalidInput", errors: [{ pointer: "/boundary", code: "crosses_antimeridian" }] });
  });
});

describe("New market", () => {
  it("requires a choice for the rounding, the currency display and the clock (no default, Q5)", async () => {
    const result = await commands.createMarket(fakeApi({}), form({ idempotencyKey: KEY, code: "XA", name: "Example market (illustrative)", languages: "en", defaultLanguage: "en", defaultCurrency: "XTS", roundingIncrement: "1", timeZone: "Etc/GMT-3", calendars: "GREGORIAN", conventions: "INTERNATIONAL" }));
    expect(result.outcome).toMatchObject({ status: "failed", kind: "invalidForm" });
    const pointers = result.outcome.status === "failed" ? result.outcome.errors.map((error) => error.pointer) : [];
    expect(pointers).toEqual(expect.arrayContaining(["/general/customerRounding/mode", "/general/currencyDisplay", "/general/timeOfDay/clock"]));
  });
});

describe("API client", () => {
  it("sends the Idempotency-Key, puts the market in the path and sends no X-Market header", async () => {
    const fetch = vi.fn(async () => new Response(JSON.stringify(request()), { status: 201, headers: { "Content-Type": "application/json" } }));
    const api = createMarketSetupApi({ baseUrl: "http://api.test/", fetch: fetch as unknown as typeof globalThis.fetch });
    await api.createGoLiveRequest(CODE, {}, KEY);
    const [url, init] = fetch.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe(`http://api.test/api/v1/admin/markets/${CODE}/go-live-requests`);
    const headers = init.headers as Record<string, string>;
    expect(headers["Idempotency-Key"]).toBe(KEY);
    expect(Object.keys(headers).map((name) => name.toLowerCase())).not.toContain("x-market");
  });

  it("reads a problem's type, errors and items without trusting the body", async () => {
    const body = { type: "urn:home-service:problem:market-pack-incomplete", items: ["COVERAGE_ZONES", "<script>"], errors: [{ pointer: "/x", code: "y" }, { bad: true }] };
    const fetch = vi.fn(async () => new Response(JSON.stringify(body), { status: 409, headers: { "X-Correlation-Id": "corr-9" } }));
    const api = createMarketSetupApi({ baseUrl: "http://api.test", fetch: fetch as unknown as typeof globalThis.fetch });
    const result = await api.createGoLiveRequest(CODE, {}, KEY);
    expect(result).toEqual({ ok: false, problem: { status: 409, type: body.type, errors: [{ pointer: "/x", code: "y" }], items: ["COVERAGE_ZONES"] }, correlationId: "corr-9" });
  });
});

describe("Go-live requests of the market list", () => {
  it("follows nextCursor to the last page", async () => {
    const pages: Record<string, { items: ReturnType<typeof request>[]; nextCursor?: string }> = {
      first: { items: [request({ id: "01a2d5a0-0000-7000-8000-00000000c011" })], nextCursor: "page-2" },
      "page-2": { items: [request({ id: "01a2d5a0-0000-7000-8000-00000000c012" })] },
    };
    const listGoLiveRequests = vi.fn(async (query?: { cursor?: string }) => ok(pages[query?.cursor ?? "first"]!));
    const result = await allGoLiveRequests(fakeApi({ listGoLiveRequests }), { status: "PENDING" });
    expect(listGoLiveRequests.mock.calls.map(([query]) => query)).toEqual([{ status: "PENDING" }, { status: "PENDING", cursor: "page-2" }]);
    expect(result.ok && result.data.items.map((item) => item.id)).toEqual(["01a2d5a0-0000-7000-8000-00000000c011", "01a2d5a0-0000-7000-8000-00000000c012"]);
  });

  it("sends the cursor as the contract's `cursor` query parameter", async () => {
    const fetch = vi.fn(async (_url: string) => new Response(JSON.stringify({ items: [] }), { status: 200, headers: { "content-type": "application/json" } }));
    const api = createMarketSetupApi({ baseUrl: "http://api.test", fetch: fetch as unknown as typeof globalThis.fetch });
    await api.listGoLiveRequests({ status: "PENDING", cursor: "page-2" });
    expect(String(fetch.mock.calls[0]![0])).toBe("http://api.test/api/v1/admin/go-live-requests?status=PENDING&cursor=page-2");
  });
});
