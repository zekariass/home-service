import { vi } from "vitest";

import type { AdminOffer, AdminOfferPrice, AdminOfferVersion, AdminRequest, AdminRequestSummary } from "@/features/requests/api";

/*
 * Test data for the request queue, request review and offer builder, after booking.yaml's examples
 * (P1.A0-C). Every price is illustrative (Design §5.2), and every name, phone number and address is
 * obviously fake: no personal data.
 */

export const BASE = "https://api.example.test";
export const REQUEST_ID = "01a2c100-0000-7000-8000-000000000001";
export const OFFER_ID = "01a2c100-0000-7000-8000-0000000000b1";
export const CUSTOMER_ID = "01a2c100-0000-7000-8000-0000000000c1";
export const STAFF_ID = "01a2c100-0000-7000-8000-0000000000f1";
export const PROVIDER_ID = "01a2c100-0000-7000-8000-0000000000d1";
export const FORM_VERSION_ID = "01a2a96c-a780-7101-8000-000000000001";
export const REFERENCE = "RQ-4F7K-2M9X";
export const OFFER_REFERENCE = "OF-7K2M-9XQ4";
export const REQUEST_PATH = `/api/v1/admin/requests/${REQUEST_ID}`;
export const OFFER_PATH = `/api/v1/admin/offers/${OFFER_ID}`;

/** The instant the tests render at: 30 minutes before the request's SLA is due. */
export const NOW = Date.parse("2027-01-08T09:00:00Z");

export function summary(overrides: Partial<AdminRequestSummary> = {}): AdminRequestSummary {
  return {
    id: REQUEST_ID,
    reference: REFERENCE,
    status: "SUBMITTED",
    serviceCode: "house-cleaning",
    model: "ONE_TIME_VISIT",
    source: "PHONE",
    customerId: CUSTOMER_ID,
    createdAt: "2027-01-08T08:00:00Z",
    submittedAt: "2027-01-08T08:05:00Z",
    slaKind: "FIRST_RESPONSE",
    slaDueAt: "2027-01-08T09:30:00Z",
    ...overrides,
  };
}

export function request(overrides: Partial<AdminRequest> = {}): AdminRequest {
  return {
    id: REQUEST_ID,
    reference: REFERENCE,
    status: "UNDER_REVIEW",
    serviceCode: "house-cleaning",
    variantCode: "deep",
    model: "ONE_TIME_VISIT",
    form: { formVersion: 1, formVersionId: FORM_VERSION_ID, answers: { bedrooms: 2, pets: false } },
    serviceAddress: { values: { street: "Example Street 1 (fake)" } },
    preferredSchedule: { type: "ONE_TIME", date: "2027-01-12", startTime: "08:00", durationMinutes: 240 },
    customerNotes: "Gate code is on the fake note (test)",
    source: "PHONE",
    customerId: CUSTOMER_ID,
    createdByStaffId: STAFF_ID,
    slaKind: "QUOTE",
    slaDueAt: "2027-01-08T09:30:00Z",
    offerExpectedBy: "2027-01-08T09:30:00Z",
    createdAt: "2027-01-08T08:00:00Z",
    submittedAt: "2027-01-08T08:05:00Z",
    updatedAt: "2027-01-08T08:10:00Z",
    lockVersion: 4,
    ...overrides,
  };
}

/** A price as the backend calculates it (illustrative amounts). The client never adds these up. */
export function price(overrides: Partial<AdminOfferPrice> = {}): AdminOfferPrice {
  return {
    snapshotId: "01a2c100-0000-7000-8000-0000000000e1",
    total: { amount: "1250.00", currency: "ETB" },
    lines: [
      { rule: "visit", type: "BASE", labels: [{ language: "en", name: "Visit (illustrative)" }], amount: { amount: "950.00", currency: "ETB" }, informational: false },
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
    priceBook: { key: "house-cleaning", version: 3 },
    conditions: [],
    pricedAt: "2027-01-08T08:20:00Z",
    ...overrides,
  };
}

export function offerVersion(overrides: Partial<AdminOfferVersion> = {}): AdminOfferVersion {
  return {
    version: 1,
    status: "DRAFT",
    agreementKind: "ONE_TIME_ORDER",
    serviceCode: "house-cleaning",
    variantCode: "deep",
    schedule: { type: "ONE_TIME", date: "2027-01-12", startTime: "08:00", durationMinutes: 240 },
    timeZone: "Africa/Addis_Ababa",
    form: { formVersion: 1, formVersionId: FORM_VERSION_ID, answers: { bedrooms: 2, pets: false } },
    price: price(),
    inclusions: [{ code: "kitchen", names: [{ language: "en", name: "Kitchen (illustrative)" }] }],
    exclusions: [],
    policies: [{ kind: "CANCELLATION", key: "house-cleaning.deep", version: 1 }],
    providerArrangement: { kind: "TO_BE_ASSIGNED" },
    createdAt: "2027-01-08T08:20:00Z",
    createdByStaffId: STAFF_ID,
    ...overrides,
  };
}

export function offer(versions: AdminOfferVersion[] = [offerVersion()], overrides: Partial<AdminOffer> = {}): AdminOffer {
  const draft = versions.find((version) => version.status === "DRAFT");
  const sent = versions.find((version) => version.status === "SENT");
  return {
    id: OFFER_ID,
    reference: OFFER_REFERENCE,
    requestId: REQUEST_ID,
    latestVersion: Math.max(...versions.map((version) => version.version)),
    ...(draft === undefined ? {} : { draftVersion: draft.version }),
    ...(sent === undefined ? {} : { acceptableVersion: sent.version }),
    versions,
    createdAt: "2027-01-08T08:20:00Z",
    lockVersion: 7,
    ...overrides,
  };
}

/** Version 1 sent and version 2 drafted from it (the "Revised offer v2" frame). */
export function revised(): AdminOffer {
  return offer([
    offerVersion({ version: 2, status: "DRAFT", price: price({ total: { amount: "1375.00", currency: "ETB" } }) }),
    offerVersion({ version: 1, status: "SENT", sentAt: "2027-01-08T08:30:00Z", expiresAt: "2027-01-09T08:30:00Z" }),
  ]);
}

interface Route {
  readonly method: string;
  readonly path: string | RegExp;
  readonly status: number;
  readonly body?: unknown;
  readonly correlationId?: string;
}

/** A fake `fetch` answering each route, recording every call (method, URL, headers and JSON body). */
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

/** A form as a page submits it, with the market it was rendered for. */
export function form(values: Record<string, string | readonly string[]>): FormData {
  const data = new FormData();
  const entries: [string, string | readonly string[]][] = Object.entries({ market: "ET", ...values });
  for (const [name, value] of entries) {
    for (const item of typeof value === "string" ? [value] : value) data.append(name, item);
  }
  return data;
}

/** A valid offer builder form: a one-time visit, assigned after payment. */
export const BUILDER = {
  variantCode: "deep",
  agreementKind: "ONE_TIME_ORDER",
  scheduleType: "ONE_TIME",
  date: "2027-01-12",
  startTime: "08:00",
  durationMinutes: "240",
  providerArrangement: "TO_BE_ASSIGNED",
} as const;
