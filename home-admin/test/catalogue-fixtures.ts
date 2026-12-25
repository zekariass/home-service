import { vi } from "vitest";

import type { AdminService, PriceBookContent, PriceBookVersion, PriceBookVersionSummary, PriceTestRun } from "@/features/catalogue/api";

/*
 * Test data for the service configuration screen, after the contract's examples (pricing.yaml and
 * catalogue.yaml, P0.29b). Every price is illustrative (Design §5.2); no personal data.
 */

export const SERVICE_CODE = "house-cleaning";
export const V1_ID = "01a2b100-0000-7000-8000-000000000001";
export const V2_ID = "01a2b100-0000-7000-8000-000000000002";
export const SUBMISSION_ID = "01a2b100-0000-7000-8000-0000000000a1";
export const MAKER_ID = "01a2b100-0000-7000-8000-0000000000f1";
export const FINGERPRINT = "2c26b46b68ffc68ff99b453c1d30413413422d706483bfa0f98a5e886266e7ae";

export const service: AdminService = {
  code: SERVICE_CODE,
  categoryCode: "cleaning",
  riskTier: "standard",
  models: ["ONE_TIME_VISIT"],
  illustrative: true,
  active: true,
  texts: [{ language: "en", name: "House cleaning", description: "Sample service (illustrative)", needsReview: false }],
  variants: [
    { code: "regular", sortOrder: 1, active: true, texts: [{ language: "en", name: "Regular", description: "", needsReview: false }] },
    { code: "deep", sortOrder: 2, active: true, texts: [{ language: "en", name: "Deep", description: "", needsReview: false }] },
  ],
  zoneIds: [],
  formInEffect: { serviceCode: SERVICE_CODE, version: 1, versionId: "01a2a96c-a780-7101-8000-000000000001" },
};

export function content(visit: string, expected: string): PriceBookContent {
  return {
    currency: "ETB",
    variants: ["regular", "deep"],
    dimensions: { bedrooms: "COUNT" },
    rules: [
      { type: "BASE", code: "visit", labels: { en: "Visit (illustrative)" }, amount: visit },
      { type: "PER_UNIT", code: "bedrooms", labels: { en: "Per bedroom (illustrative)" }, dimension: "bedrooms", rate: "150.00" },
      { type: "ROUNDING", code: "rounding", labels: { en: "Rounding (illustrative)" }, increment: "1", mode: "HALF_UP", lineMode: "HALF_UP" },
    ],
    testCases: [{ name: "two-bedrooms", input: { variant: "regular", dimensions: { bedrooms: 2 } }, expected: { total: expected } }],
  };
}

export function version(overrides: Partial<PriceBookVersion> = {}): PriceBookVersion {
  return {
    serviceCode: SERVICE_CODE,
    version: 2,
    versionId: V2_ID,
    status: "DRAFT",
    lockVersion: 3,
    inEffect: false,
    changeSummary: "Visit up by ETB 50.00 (illustrative)",
    contentHash: "3e23e8160039594a33894f6564e1b1348bbd7a0088d42c4acb73eeaed59c009d",
    createdAt: "2027-01-20T08:00:00Z",
    updatedAt: "2027-01-20T08:00:00Z",
    formVersion: { serviceCode: SERVICE_CODE, version: 1, versionId: "01a2a96c-a780-7101-8000-000000000001" },
    content: content("350.00", "650.00"),
    ...overrides,
  };
}

export const inEffect: PriceBookVersion = {
  ...version({ version: 1, versionId: V1_ID, status: "PUBLISHED", inEffect: true, effectiveFrom: "2027-01-01T00:00:00Z", lockVersion: 5 }),
  content: content("300.00", "600.00"),
};

export const pending: PriceBookVersion = version({
  status: "PENDING_APPROVAL",
  submissionId: SUBMISSION_ID,
  requestedEffectiveFrom: "2027-02-01T06:00:00Z",
  approval: {
    id: "01a2b100-0000-7000-8000-0000000000b1",
    action: "pricing.publish-price-book",
    subjectType: "price-book-version",
    subjectId: V2_ID,
    summary: "Publish house-cleaning price book v2 (illustrative)",
    requiredPermission: "pricing.approve-price-books",
    status: "PENDING",
    makerId: MAKER_ID,
    requestedAt: "2027-01-20T09:00:00Z",
  },
});

export const summary = (item: PriceBookVersion): PriceBookVersionSummary => ({
  serviceCode: item.serviceCode,
  version: item.version,
  versionId: item.versionId,
  status: item.status,
  lockVersion: item.lockVersion,
  inEffect: item.inEffect,
  effectiveFrom: item.effectiveFrom,
  requestedEffectiveFrom: item.requestedEffectiveFrom,
  submissionId: item.submissionId,
  changeSummary: item.changeSummary,
  contentHash: item.contentHash,
  createdAt: item.createdAt,
  updatedAt: item.updatedAt,
});

/** The contract's example run: v2's own case passes, v1's case shows the price change. */
export function testRun(ownOutcome: "PASSED" | "CHANGED" = "PASSED"): PriceTestRun {
  return {
    tested: { key: SERVICE_CODE, version: 2 },
    contentHash: "7c211433f02071597741e6ff5a8ea34789abd437c211433f02071597741e6ff5",
    supersedes: { key: SERVICE_CODE, version: 1 },
    fingerprint: FINGERPRINT,
    passed: false,
    ownTestCasesPassed: ownOutcome === "PASSED",
    summary: "Price test run (developer text)",
    results: [
      {
        definedIn: { key: SERVICE_CODE, version: 2 },
        name: "two-bedrooms",
        outcome: ownOutcome,
        expectedTotal: { amount: ownOutcome === "PASSED" ? "650.00" : "7200.00", currency: "ETB" },
        computed: {
          total: { amount: "650.00", currency: "ETB" },
          lines: [
            { rule: "visit", type: "BASE", labels: [{ language: "en", name: "Visit (illustrative)" }], amount: { amount: "350.00", currency: "ETB" }, informational: false },
            {
              rule: "bedrooms",
              type: "PER_UNIT",
              labels: [{ language: "en", name: "Per bedroom (illustrative)" }],
              quantity: 2,
              unitAmount: { amount: "150.00", currency: "ETB" },
              amount: { amount: "300.00", currency: "ETB" },
              informational: false,
            },
          ],
        },
      },
      {
        definedIn: { key: SERVICE_CODE, version: 1 },
        name: "two-bedrooms",
        outcome: "CHANGED",
        expectedTotal: { amount: "600.00", currency: "ETB" },
        computed: { total: { amount: "650.00", currency: "ETB" }, lines: [] },
      },
    ],
  } as PriceTestRun;
}

interface Route {
  readonly method: string;
  readonly path: string | RegExp;
  readonly status: number;
  readonly body?: unknown;
  readonly correlationId?: string;
}

/** A fake `fetch` answering by method and path, recording every request. */
export function fakeFetch(routes: readonly Route[]) {
  const calls: { method: string; url: string; headers: Record<string, string>; body: unknown }[] = [];
  const fetch = vi.fn(async (url: string | URL, init: RequestInit = {}) => {
    const method = init.method ?? "GET";
    const path = new URL(String(url)).pathname;
    const headers = Object.fromEntries(Object.entries((init.headers ?? {}) as Record<string, string>));
    calls.push({ method, url: String(url), headers, body: init.body === undefined ? undefined : JSON.parse(String(init.body)) });
    const route = routes.find((candidate) => candidate.method === method && (typeof candidate.path === "string" ? candidate.path === path : candidate.path.test(path)));
    if (route === undefined) return new Response(JSON.stringify({ type: "about:blank", title: "Not Found", status: 404 }), { status: 404 });
    const responseHeaders = new Headers({ "Content-Type": route.status >= 400 ? "application/problem+json" : "application/json" });
    if (route.correlationId !== undefined) responseHeaders.set("X-Correlation-Id", route.correlationId);
    return new Response(route.body === undefined ? null : JSON.stringify(route.body), { status: route.status, headers: responseHeaders });
  });
  return { fetch: fetch as unknown as typeof globalThis.fetch, calls };
}

export const BASE = "https://api.example.test";
export const PRICE_BOOK_PATH = `/api/v1/admin/pricing/price-books/${SERVICE_CODE}/versions`;
export const SERVICE_PATH = `/api/v1/admin/catalogue/services/${SERVICE_CODE}`;
