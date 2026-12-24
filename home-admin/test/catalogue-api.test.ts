import { describe, expect, it } from "vitest";

import { createCatalogueApi } from "@/features/catalogue/api";
import * as commands from "@/features/catalogue/commands";
import { loadPriceBookVersion, loadServices } from "@/features/catalogue/load";

import { BASE, content, fakeFetch, FINGERPRINT, inEffect, pending, PRICE_BOOK_PATH, SERVICE_CODE, SERVICE_PATH, service, SUBMISSION_ID, summary, testRun, V1_ID, V2_ID, version } from "./catalogue-fixtures";

const KEY = "3f1c2a9e-0000-4000-8000-000000000001";

function fields(values: Record<string, string>): FormData {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
}

const ref = { serviceCode: SERVICE_CODE, versionId: V2_ID, lockVersion: "3", idempotencyKey: KEY };

describe("Catalogue API client", () => {
  it("sends X-Market on every request and returns the correlation ID", async () => {
    const { fetch, calls } = fakeFetch([{ method: "GET", path: "/api/v1/admin/catalogue/services", status: 200, body: { items: [] }, correlationId: "corr-1" }]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const result = await api.listServices();
    expect(result).toEqual({ ok: true, data: { items: [] }, correlationId: "corr-1" });
    expect(calls[0].headers["X-Market"]).toBe("ET");
    expect(calls[0].headers["Idempotency-Key"]).toBeUndefined();
  });

  it("refuses a path segment that is not a service code or a version ID", async () => {
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch: fakeFetch([]).fetch });
    expect(() => api.getService("../markets")).toThrow();
    expect(() => api.getPriceBookVersion(SERVICE_CODE, "1;drop")).toThrow();
  });

  it("returns the problem and its correlation ID on an error", async () => {
    const { fetch } = fakeFetch([
      { method: "GET", path: `${PRICE_BOOK_PATH}/${V2_ID}`, status: 404, body: { type: "about:blank", title: "Not Found", status: 404 }, correlationId: "corr-404" },
    ]);
    const result = await createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }).getPriceBookVersion(SERVICE_CODE, V2_ID);
    expect(result).toMatchObject({ ok: false, problem: { status: 404 }, correlationId: "corr-404" });
  });

  it("reports an unreachable API without a correlation ID", async () => {
    const fetch = (async () => {
      throw new TypeError("fetch failed");
    }) as unknown as typeof globalThis.fetch;
    const result = await createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }).listServices();
    expect(result).toMatchObject({ ok: false, problem: { status: null }, correlationId: null });
  });
});

describe("Commands", () => {
  it("sends the user action's Idempotency-Key and the lockVersion, and the same key again on a retry", async () => {
    const { fetch, calls } = fakeFetch([{ method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/submission`, status: 503, body: { type: "about:blank", status: 503 } }]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const form = fields({ ...ref, effectiveFrom: "2027-02-01T09:00", note: "  Visit up (illustrative) " });
    const first = await commands.submitPriceBookVersion(api, form, "Africa/Addis_Ababa");
    expect(first.outcome).toMatchObject({ status: "failed", kind: "unavailable", retryable: true, attempt: KEY });
    await commands.submitPriceBookVersion(api, form, "Africa/Addis_Ababa");
    expect(calls.map((call) => call.headers["Idempotency-Key"])).toEqual([KEY, KEY]);
    expect(calls[0].body).toEqual({ lockVersion: 3, effectiveFrom: "2027-02-01T06:00:00Z", note: "Visit up (illustrative)" });
  });

  it("does not call the API when the key or the version is missing or tampered with", async () => {
    const { fetch, calls } = fakeFetch([]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    expect((await commands.withdrawPriceBookVersion(api, fields({ ...ref, idempotencyKey: "short" }))).outcome).toMatchObject({ kind: "invalidForm" });
    expect((await commands.withdrawPriceBookVersion(api, fields({ ...ref, lockVersion: "x" }))).outcome).toMatchObject({ kind: "invalidForm" });
    expect(calls).toHaveLength(0);
  });

  it("updates a draft with its lockVersion and maps 409 concurrent-change", async () => {
    const { fetch, calls } = fakeFetch([
      { method: "PUT", path: `${PRICE_BOOK_PATH}/${V2_ID}`, status: 409, body: { type: "urn:home-service:problem:concurrent-change", status: 409 }, correlationId: "corr-409" },
    ]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const result = await commands.savePriceBookDraft(api, fields({ ...ref, content: JSON.stringify(content("350.00", "650.00")), changeSummary: "" }));
    expect(result.outcome).toMatchObject({ status: "failed", kind: "concurrentChange", retryable: false, correlationId: "corr-409" });
    expect(calls[0].body).toEqual({ lockVersion: 3, content: content("350.00", "650.00") });
    // The update has no Idempotency-Key in the contract.
    expect(calls[0].headers["Idempotency-Key"]).toBeUndefined();
  });

  it("creates a draft with a key and opens its page", async () => {
    const { fetch, calls } = fakeFetch([{ method: "POST", path: PRICE_BOOK_PATH, status: 201, body: version() }]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const result = await commands.savePriceBookDraft(api, fields({ serviceCode: SERVICE_CODE, versionId: "", lockVersion: "", idempotencyKey: KEY, content: JSON.stringify(content("350.00", "650.00")) }));
    expect(result).toMatchObject({ madeVersionId: V2_ID, redirectTo: `/catalogue/${SERVICE_CODE}/price-book/${V2_ID}` });
    expect(calls[0].headers["Idempotency-Key"]).toBe(KEY);
  });

  it("returns the test run of 422 price-test-cases-failed", async () => {
    const run = testRun("CHANGED");
    const { fetch } = fakeFetch([
      { method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/submission`, status: 422, body: { type: "urn:home-service:problem:price-test-cases-failed", status: 422, testRun: run } },
    ]);
    const result = await commands.submitPriceBookVersion(createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }), fields(ref), "UTC");
    expect(result.outcome).toMatchObject({ kind: "testCasesFailed", testRun: { fingerprint: FINGERPRINT } });
  });

  it("approves with the reviewed submission and test run, and maps the 409s that guard them", async () => {
    const { fetch, calls } = fakeFetch([
      { method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/decision`, status: 409, body: { type: "urn:home-service:problem:price-test-run-changed", status: 409 } },
    ]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const form = fields({ serviceCode: SERVICE_CODE, versionId: V2_ID, idempotencyKey: KEY, decision: "APPROVE", reviewedSubmission: SUBMISSION_ID, reviewedTestRun: FINGERPRINT });
    const result = await commands.decidePriceBookVersion(api, form);
    expect(result.outcome).toMatchObject({ kind: "testRunChanged", retryable: false });
    expect(calls[0].body).toEqual({ decision: "APPROVE", reviewedSubmission: SUBMISSION_ID, reviewedTestRun: FINGERPRINT });
    expect(calls[0].headers["Idempotency-Key"]).toBe(KEY);
  });

  it("maps 409 price-submission-changed and requires a reason to reject", async () => {
    const { fetch, calls } = fakeFetch([
      { method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/decision`, status: 409, body: { type: "urn:home-service:problem:price-submission-changed", status: 409 } },
    ]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const reject = { serviceCode: SERVICE_CODE, versionId: V2_ID, idempotencyKey: KEY, decision: "REJECT", reviewedSubmission: SUBMISSION_ID, reviewedTestRun: "" };
    expect((await commands.decidePriceBookVersion(api, fields(reject))).outcome).toMatchObject({ kind: "invalidForm", errors: [{ pointer: "/reason", code: "required" }] });
    expect(calls).toHaveLength(0);
    const result = await commands.decidePriceBookVersion(api, fields({ ...reject, reason: "Visit price not agreed (illustrative)" }));
    expect(result.outcome).toMatchObject({ kind: "submissionChanged" });
    expect(calls[0].body).toEqual({ decision: "REJECT", reviewedSubmission: SUBMISSION_ID, reason: "Visit price not agreed (illustrative)" });
  });

  it("maps 422 effective-time-passed on the checker's approval (pricing.yaml decideAdminPriceBookVersion)", async () => {
    const { fetch } = fakeFetch([
      { method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/decision`, status: 422, body: { type: "urn:home-service:problem:effective-time-passed", status: 422 } },
    ]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const approve = { serviceCode: SERVICE_CODE, versionId: V2_ID, idempotencyKey: KEY, decision: "APPROVE", reviewedSubmission: SUBMISSION_ID, reviewedTestRun: FINGERPRINT };
    expect((await commands.decidePriceBookVersion(api, fields(approve))).outcome).toMatchObject({ kind: "effectiveTimePassed", retryable: false });
  });

  it("refuses a time that is not one, does not exist or occurs twice, before calling the API", async () => {
    const { fetch, calls } = fakeFetch([]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    const cases: [string, string, string][] = [
      ["next week", "UTC", "invalid_time"],
      ["2026-03-08T02:30", "America/New_York", "nonexistent_time"],
      ["2026-11-01T01:30", "America/New_York", "ambiguous_time"],
    ];
    for (const [effectiveFrom, zone, code] of cases) {
      expect((await commands.submitPriceBookVersion(api, fields({ ...ref, effectiveFrom }), zone)).outcome).toMatchObject({
        kind: "invalidForm",
        errors: [{ pointer: "/effectiveFrom", code }],
      });
    }
    expect(calls).toHaveLength(0);
  });

  it("cancels a scheduled version only with a reason", async () => {
    const { fetch, calls } = fakeFetch([{ method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/cancellation`, status: 200, body: version({ status: "ARCHIVED" }) }]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    expect((await commands.cancelPriceBookVersion(api, fields(ref))).outcome).toMatchObject({ kind: "invalidForm" });
    expect((await commands.cancelPriceBookVersion(api, fields({ ...ref, reason: "Launch moved (illustrative)" }))).outcome).toMatchObject({ status: "done" });
    expect(calls[0].body).toEqual({ lockVersion: 3, reason: "Launch moved (illustrative)" });
  });

  it("publishes a form version and discards a form draft with their keys", async () => {
    const { fetch, calls } = fakeFetch([
      { method: "POST", path: /\/form-versions\/[^/]+\/publication$/, status: 200, body: {} },
      { method: "POST", path: /\/form-versions\/[^/]+\/discard$/, status: 200, body: {} },
    ]);
    const api = createCatalogueApi({ baseUrl: BASE, market: "ET", fetch });
    await commands.publishFormVersion(api, fields(ref), "UTC");
    await commands.discardFormDraft(api, fields({ ...ref, idempotencyKey: "3f1c2a9e-0000-4000-8000-000000000002" }));
    expect(calls.map((call) => [call.url.replace(BASE, ""), call.headers["Idempotency-Key"], call.body])).toEqual([
      [`${SERVICE_PATH}/form-versions/${V2_ID}/publication`, KEY, { lockVersion: 3 }],
      [`${SERVICE_PATH}/form-versions/${V2_ID}/discard`, "3f1c2a9e-0000-4000-8000-000000000002", { lockVersion: 3 }],
    ]);
  });

  it("refuses a form definition that is not JSON before calling the API", async () => {
    const { fetch, calls } = fakeFetch([]);
    const result = await commands.saveFormDraft(createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }), fields({ ...ref, definition: "{ questions: " }));
    expect(result.outcome).toMatchObject({ kind: "invalidForm", errors: [{ pointer: "/definition", code: "invalid_json" }] });
    expect(calls).toHaveLength(0);
  });
});

describe("Loading a version page", () => {
  it("runs the test cases and compares with the version the run supersedes", async () => {
    const { fetch, calls } = fakeFetch([
      { method: "GET", path: SERVICE_PATH, status: 200, body: service },
      { method: "GET", path: `${PRICE_BOOK_PATH}/${V2_ID}`, status: 200, body: pending },
      { method: "GET", path: `${PRICE_BOOK_PATH}/${V1_ID}`, status: 200, body: inEffect },
      { method: "GET", path: PRICE_BOOK_PATH, status: 200, body: { items: [summary(inEffect), summary(pending)] } },
      { method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/test-runs`, status: 200, body: testRun() },
    ]);
    const state = await loadPriceBookVersion(createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }), SERVICE_CODE, V2_ID, true);
    expect(state.kind).toBe("loaded");
    if (state.kind !== "loaded") return;
    expect(state.compareWith?.versionId).toBe(V1_ID);
    expect(state.run).toMatchObject({ fingerprint: FINGERPRINT });
    // The test run takes no Idempotency-Key: it changes nothing.
    expect(calls.find((call) => call.method === "POST")?.headers["Idempotency-Key"]).toBeUndefined();
  });

  it("keeps the page when only the test run fails", async () => {
    const { fetch } = fakeFetch([
      { method: "GET", path: SERVICE_PATH, status: 200, body: service },
      { method: "GET", path: `${PRICE_BOOK_PATH}/${V2_ID}`, status: 200, body: version() },
      { method: "GET", path: PRICE_BOOK_PATH, status: 200, body: { items: [summary(version())] } },
      { method: "POST", path: `${PRICE_BOOK_PATH}/${V2_ID}/test-runs`, status: 500, body: {}, correlationId: "corr-run" },
    ]);
    const state = await loadPriceBookVersion(createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }), SERVICE_CODE, V2_ID, true);
    expect(state).toMatchObject({ kind: "loaded", run: { kind: "failed", correlationId: "corr-run" }, compareWith: null });
  });

  it("fails the services list with the correlation ID", async () => {
    const { fetch } = fakeFetch([{ method: "GET", path: "/api/v1/admin/catalogue/services", status: 500, body: {}, correlationId: "corr-500" }]);
    expect(await loadServices(createCatalogueApi({ baseUrl: BASE, market: "ET", fetch }))).toEqual({ kind: "failed", status: 500, correlationId: "corr-500" });
  });
});
