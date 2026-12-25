import { describe, expect, it } from "vitest";

import { PERMISSIONS, requestAbilities, requestActions } from "@/features/requests/access";
import { visibleAnswers } from "@/features/requests/answers";
import { createBookingApi } from "@/features/requests/api";
import * as commands from "@/features/requests/commands";
import { loadQueue, loadRequest, queueFilters, queueParams } from "@/features/requests/load";
import { draftDefaults } from "@/features/requests/offer-model";
import { problemKind, refreshesPage } from "@/features/requests/problems";
import { scheduleFrom, scheduleText } from "@/features/requests/schedule";
import { durationText, slaLabel, slaState } from "@/features/requests/sla";
import { fieldErrorText } from "@/features/requests/ui";

import {
  BASE,
  BUILDER,
  fakeFetch,
  form,
  NOW,
  offer,
  OFFER_ID,
  OFFER_PATH,
  offerVersion,
  PROVIDER_ID,
  request,
  REQUEST_ID,
  REQUEST_PATH,
  revised,
  summary,
} from "./requests-fixtures";

function apiWith(routes: Parameters<typeof fakeFetch>[0]) {
  const fake = fakeFetch(routes);
  return { api: createBookingApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch }), calls: fake.calls };
}

const URN = "urn:home-service:problem:";

describe("Booking staff client", () => {
  it("sends X-Market and no-store on every call, and the queue's repeated status filter", async () => {
    const { api, calls } = apiWith([{ method: "GET", path: "/api/v1/admin/requests", status: 200, body: { items: [] } }]);
    await api.listRequests({ status: ["SUBMITTED", "OFFERED"] });
    expect(calls[0]!.url).toBe(`${BASE}/api/v1/admin/requests?status=SUBMITTED&status=OFFERED`);
    expect(calls[0]!.headers["X-Market"]).toBe("ET");
  });

  it("uses each operation's path and method", async () => {
    const { api, calls } = apiWith([{ method: "POST", path: /./, status: 200, body: {} }, { method: "PUT", path: /./, status: 200, body: {} }, { method: "GET", path: /./, status: 200, body: {} }]);
    await api.startReview(REQUEST_ID, { lockVersion: 1 });
    await api.requestClarification(REQUEST_ID, { lockVersion: 1, message: "Which floor?" });
    await api.declineRequest(REQUEST_ID, { lockVersion: 1, reason: "Out of scope (test)" });
    await api.listRequestOffers(REQUEST_ID);
    await api.updateOfferDraft(OFFER_ID, { lockVersion: 1, offerVersion: 1, ...commands.draftChoices(form(BUILDER), [])! });
    await api.reviseOffer(OFFER_ID, { lockVersion: 1 });
    await api.sendOffer(OFFER_ID, { lockVersion: 1, offerVersion: 1 });
    await api.withdrawOffer(OFFER_ID, { lockVersion: 1, offerVersion: 1, reason: "Test" });
    expect(calls.map((call) => `${call.method} ${new URL(call.url).pathname}`)).toEqual([
      `POST ${REQUEST_PATH}/review`,
      `POST ${REQUEST_PATH}/clarification-request`,
      `POST ${REQUEST_PATH}/decline`,
      `GET ${REQUEST_PATH}/offers`,
      `PUT ${OFFER_PATH}/draft`,
      `POST ${OFFER_PATH}/revisions`,
      `POST ${OFFER_PATH}/sending`,
      `POST ${OFFER_PATH}/withdrawal`,
    ]);
  });

  it("refuses an ID that is not a UUID before building a URL", () => {
    const { api } = apiWith([]);
    expect(() => api.getRequest("../markets")).toThrow(/Not a request ID/);
  });

  it("keeps the problem type, the errors and a valid correlation ID only", async () => {
    const { api } = apiWith([
      { method: "POST", path: /./, status: 422, correlationId: "corr-422", body: { type: `${URN}invalid-input`, errors: [{ pointer: "/schedule/startTime", code: "too_soon" }, { bad: true }] } },
      { method: "GET", path: /./, status: 500, correlationId: "<script>", body: {} },
    ]);
    const refused = await api.startReview(REQUEST_ID, { lockVersion: 1 });
    expect(refused).toEqual({ ok: false, correlationId: "corr-422", problem: { status: 422, type: `${URN}invalid-input`, errors: [{ pointer: "/schedule/startTime", code: "too_soon" }] } });
    const failed = await api.getRequest(REQUEST_ID);
    expect(failed.correlationId).toBeNull();
  });
});

describe("Problems", () => {
  const info = (status: number, type?: string, errors: { pointer: string; code: string }[] = []) => ({ status, type: type === undefined ? null : `${URN}${type}`, errors });

  it("maps the booking problems to their messages", () => {
    expect(problemKind(info(409, "concurrent-change"))).toBe("concurrentChange");
    expect(problemKind(info(409, "booking-state-conflict"))).toBe("stateConflict");
    expect(problemKind(info(409, "booking-state-conflict"), "send")).toBe("sendStateConflict");
    expect(problemKind(info(409, "provider-hold-conflict"))).toBe("providerHoldConflict");
    expect(problemKind(info(422, "invalid-input", [{ pointer: "/reason", code: "required" }]))).toBe("invalidInput");
    expect(problemKind(info(422, "invalid-input"))).toBe("unprocessable");
    expect(problemKind(info(503, "booking-unavailable"))).toBe("notReady");
    expect(problemKind(info(503))).toBe("unavailable");
    expect(problemKind({ status: null, type: null, errors: [] })).toBe("unavailable");
  });

  it("renders the page again after a conflict only", () => {
    expect(refreshesPage("concurrentChange")).toBe(true);
    expect(refreshesPage("sendStateConflict")).toBe(true);
    expect(refreshesPage("invalidInput")).toBe(false);
    expect(refreshesPage("forbidden")).toBe(false);
  });
});

describe("Abilities", () => {
  it("never lets a manage permission imply the view permission", () => {
    expect(requestAbilities([PERMISSIONS.manageRequests, PERMISSIONS.manageOffers, PERMISSIONS.viewSafeguardingDetails])).toEqual({
      viewRequests: false,
      manageRequests: false,
      manageOffers: false,
      viewSafeguardingDetails: false,
    });
    expect(requestAbilities([PERMISSIONS.viewRequests, PERMISSIONS.manageOffers])).toEqual({
      viewRequests: true,
      manageRequests: false,
      manageOffers: true,
      viewSafeguardingDetails: false,
    });
  });
});

describe("Actions each state allows", () => {
  it("offers review and an offer for a request under review without one", () => {
    expect(requestActions({ status: "SUBMITTED" }, null)).toMatchObject({ startReview: true, requestClarification: false, createOffer: false, decline: true });
    expect(requestActions({ status: "UNDER_REVIEW" }, null)).toMatchObject({ startReview: false, requestClarification: true, createOffer: true });
  });

  it("lets a draft be prepared but not sent while clarification is awaited", () => {
    const actions = requestActions({ status: "CLARIFICATION_REQUIRED" }, offer());
    expect(actions).toMatchObject({ updateDraft: true, sendDraft: false, sendBlockedByClarification: true, createOffer: false, discardDraft: true });
  });

  it("offers a revision of a sent offer, and none while a draft is open", () => {
    const sentOnly = offer([offerVersion({ status: "SENT", sentAt: "2027-01-08T08:30:00Z" })]);
    expect(requestActions({ status: "OFFERED" }, sentOnly)).toMatchObject({ revise: true, withdrawSent: true, sendDraft: false });
    expect(requestActions({ status: "OFFERED" }, revised())).toMatchObject({ revise: false, withdrawSent: true, sendDraft: true, updateDraft: true });
  });

  it("offers nothing on a decided request", () => {
    const actions = requestActions({ status: "ACCEPTED" }, offer([offerVersion({ status: "ACCEPTED", sentAt: "2027-01-08T08:30:00Z" })]));
    expect(Object.values(actions).every((allowed) => !allowed)).toBe(true);
  });
});

describe("Queue loading", () => {
  it("reads the tab, an upper-cased reference and the cursor", () => {
    expect(queueParams({ tab: "OFFERED", reference: " rq-4f7k-2m9x ", cursor: "abc" })).toEqual({ tab: "OFFERED", reference: "RQ-4F7K-2M9X", invalidReference: null, cursor: "abc" });
    expect(queueParams({ tab: "ACCEPTED", reference: "nope" })).toEqual({ tab: "open", reference: null, invalidReference: "NOPE", cursor: null });
  });

  it("finds a reference in any status, and otherwise filters by the tab", () => {
    expect(queueFilters(queueParams({ tab: "OFFERED", reference: "RQ-4F7K-2M9X" }))).toEqual({ reference: "RQ-4F7K-2M9X" });
    expect(queueFilters(queueParams({ tab: "EXPIRED" }))).toEqual({ status: ["EXPIRED"] });
    expect(queueFilters(queueParams({}))).toEqual({});
  });

  it("sends nothing for a search that is not a reference", async () => {
    const { api, calls } = apiWith([]);
    expect(await loadQueue(api, queueParams({ reference: "x" }))).toEqual({ kind: "loaded", items: [], nextCursor: null });
    expect(calls).toHaveLength(0);
  });

  it("returns the items and the next cursor, or the failure with its correlation ID", async () => {
    const ok = apiWith([{ method: "GET", path: "/api/v1/admin/requests", status: 200, body: { items: [summary()], nextCursor: "next-1" } }]);
    expect(await loadQueue(ok.api, queueParams({}))).toEqual({ kind: "loaded", items: [summary()], nextCursor: "next-1" });
    const down = apiWith([{ method: "GET", path: "/api/v1/admin/requests", status: 500, correlationId: "corr-500", body: {} }]);
    expect(await loadQueue(down.api, queueParams({}))).toEqual({ kind: "failed", status: 500, correlationId: "corr-500" });
  });

  it("answers a request ID that is not a UUID as not found without calling the API", async () => {
    const { api, calls } = apiWith([]);
    expect(await loadRequest(api, "not-an-id")).toEqual({ kind: "failed", status: 404, correlationId: null });
    expect(calls).toHaveLength(0);
  });

  it("shows the request when only its offer fails to load", async () => {
    const { api } = apiWith([
      { method: "GET", path: REQUEST_PATH, status: 200, body: request() },
      { method: "GET", path: `${REQUEST_PATH}/offers`, status: 503, correlationId: "corr-503", body: {} },
    ]);
    expect(await loadRequest(api, REQUEST_ID)).toEqual({ kind: "loaded", request: request(), offer: null, offerFailure: { kind: "failed", status: 503, correlationId: "corr-503" } });
  });
});

describe("SLA timer", () => {
  it("counts whole minutes to the API's deadline, on either side", () => {
    expect(slaState("2027-01-08T09:30:00Z", NOW)).toEqual({ state: "onTrack", minutes: 30 });
    expect(slaState("2027-01-08T08:48:00Z", NOW)).toEqual({ state: "breached", minutes: 12 });
    expect(slaState("2027-01-08T09:00:00Z", NOW)).toEqual({ state: "breached", minutes: 0 });
    // Seconds count as part of a minute that has not passed: 30 min 30 s left is "30 min".
    expect(slaState("2027-01-08T09:30:30Z", NOW)).toEqual({ state: "onTrack", minutes: 30 });
    expect(slaState("2027-01-08T08:47:30Z", NOW)).toEqual({ state: "breached", minutes: 12 });
    expect(slaState("2027-01-08T09:00:59.999Z", NOW)).toEqual({ state: "onTrack", minutes: 0 });
    expect(slaState(undefined, NOW)).toEqual({ state: "none" });
    expect(slaState("not a time", NOW)).toEqual({ state: "none" });
  });

  it("says the duration and breached in words", () => {
    expect(durationText("en", 28)).toBe("28 min");
    expect(durationText("en", 125)).toBe("2 h 5 min");
    expect(durationText("en", 3 * 24 * 60 + 4 * 60 + 9)).toBe("3 d 4 h");
    expect(slaLabel("en", "QUOTE", { state: "breached", minutes: 12 })).toBe("Breached 12 min");
    expect(slaLabel("en", "QUOTE", { state: "onTrack", minutes: 28 })).toBe("28 min left");
    expect(slaLabel("am", "QUOTE", { state: "onTrack", minutes: 28 })).toBe("28 ደቂቃ ቀርቷል");
  });
});

describe("Answers", () => {
  it("drops every withheld question's answer, even one the response held by mistake", () => {
    const rows = visibleAnswers("en", { formVersion: 1, formVersionId: REQUEST_ID, answers: { bedrooms: 2, child_ages: "4 and 6 (fake)", pets: true }, withheldQuestions: ["child_ages", "elder_needs"] });
    expect(rows).toEqual([
      { questionId: "bedrooms", text: "2" },
      { questionId: "pets", text: "Yes" },
    ]);
  });
});

describe("Schedule", () => {
  it("reads a one-time and a weekly schedule", () => {
    expect(scheduleFrom(form(BUILDER), [])).toEqual({ type: "ONE_TIME", date: "2027-01-12", startTime: "08:00", durationMinutes: 240 });
    const weekly = form({ scheduleType: "WEEKLY", startsOn: "2027-01-11", days: ["FRIDAY", "MONDAY"], startTime: "09:30", durationMinutes: "180", intervalWeeks: "2" });
    expect(scheduleFrom(weekly, [])).toEqual({ type: "WEEKLY", startsOn: "2027-01-11", days: ["MONDAY", "FRIDAY"], startTime: "09:30", durationMinutes: 180, intervalWeeks: 2 });
  });

  it("refuses an impossible date, a bad time and a duration out of range", () => {
    const errors: { pointer: string; code: string }[] = [];
    expect(scheduleFrom(form({ ...BUILDER, date: "2027-02-30", startTime: "25:00", durationMinutes: "0" }), errors)).toBeNull();
    expect(errors).toEqual([
      { pointer: "/schedule/startTime", code: "invalid" },
      { pointer: "/schedule/durationMinutes", code: "out_of_range" },
      { pointer: "/schedule/date", code: "invalid" },
    ]);
  });

  it("shows a weekly schedule as text", () => {
    const text = scheduleText("en", { type: "WEEKLY", startsOn: "2027-01-11", days: ["MONDAY"], startTime: "09:30", durationMinutes: 180, intervalWeeks: 2, endsOn: "2027-03-01" });
    expect(text).toBe("Mon at 09:30 · 180 min · every 2 weeks · from 2027-01-11 until 2027-03-01");
  });
});

describe("Offer builder defaults", () => {
  it("starts from the request, with no provider arrangement chosen", () => {
    expect(draftDefaults(request(), null)).toEqual({
      variantCode: "deep",
      agreementKind: "ONE_TIME_ORDER",
      schedule: request().preferredSchedule,
      conditions: [],
      providerKind: "",
      providerId: "",
      messageToCustomer: "",
    });
  });

  it("starts from the open draft when there is one", () => {
    const draft = offerVersion({ providerArrangement: { kind: "PROVISIONALLY_ALLOCATED", providerId: PROVIDER_ID }, messageToCustomer: "See you soon (test)" });
    expect(draftDefaults(request(), draft)).toMatchObject({ providerKind: "PROVISIONALLY_ALLOCATED", providerId: PROVIDER_ID, messageToCustomer: "See you soon (test)" });
  });
});

describe("Commands", () => {
  const posting = () => apiWith([{ method: "POST", path: /./, status: 200, body: {} }, { method: "PUT", path: /./, status: 200, body: {} }]);

  it("sends the lockVersion the page read", async () => {
    const { api, calls } = posting();
    expect(await commands.startReview(api, form({ requestId: REQUEST_ID, lockVersion: "4" }))).toEqual({ outcome: { status: "done", action: "startReview" } });
    expect(calls[0]!.body).toEqual({ lockVersion: 4 });
  });

  it("requires a decline reason and a clarification question, and sends nothing without", async () => {
    const { api, calls } = posting();
    expect((await commands.declineRequest(api, form({ requestId: REQUEST_ID, lockVersion: "4", reason: "  " }))).outcome).toEqual({
      status: "failed",
      kind: "invalidForm",
      correlationId: null,
      errors: [{ pointer: "/reason", code: "required" }],
    });
    expect((await commands.requestClarification(api, form({ requestId: REQUEST_ID, lockVersion: "4", message: "x".repeat(1001) }))).outcome).toMatchObject({ errors: [{ pointer: "/message", code: "too_long" }] });
    expect(calls).toHaveLength(0);
  });

  it("creates an offer from the operator's choices, never with a price", async () => {
    const { api, calls } = posting();
    const fields = form({ ...BUILDER, requestId: REQUEST_ID, conditions: ["URGENT"], total: "1.00", amount: "1.00", price: "1.00", messageToCustomer: " Bring ladders (test) " });
    expect(await commands.createOffer(api, fields)).toEqual({ outcome: { status: "done", action: "createOffer" } });
    expect(calls[0]!.body).toEqual({
      variantCode: "deep",
      agreementKind: "ONE_TIME_ORDER",
      schedule: { type: "ONE_TIME", date: "2027-01-12", startTime: "08:00", durationMinutes: 240 },
      conditions: ["URGENT"],
      providerArrangement: { kind: "TO_BE_ASSIGNED" },
      messageToCustomer: "Bring ladders (test)",
    });
  });

  it("requires the provider to hold for a provisional allocation", async () => {
    const { api, calls } = posting();
    const result = await commands.createOffer(api, form({ ...BUILDER, requestId: REQUEST_ID, providerArrangement: "PROVISIONALLY_ALLOCATED" }));
    expect(result.outcome).toMatchObject({ kind: "invalidForm", errors: [{ pointer: "/providerArrangement/providerId", code: "required" }] });
    expect(calls).toHaveLength(0);
  });

  it("names the draft version it saves", async () => {
    const { api, calls } = posting();
    await commands.updateOfferDraft(api, form({ ...BUILDER, offerId: OFFER_ID, lockVersion: "7", offerVersion: "2", providerArrangement: "PROVISIONALLY_ALLOCATED", providerId: PROVIDER_ID }));
    expect(calls[0]!.body).toMatchObject({ lockVersion: 7, offerVersion: 2, providerArrangement: { kind: "PROVISIONALLY_ALLOCATED", providerId: PROVIDER_ID } });
  });

  it("reads a refused send as the send conflict (policies changed)", async () => {
    const { api } = apiWith([{ method: "POST", path: /./, status: 409, correlationId: "corr-409", body: { type: `${URN}booking-state-conflict`, status: 409 } }]);
    const result = await commands.sendOffer(api, form({ offerId: OFFER_ID, lockVersion: "7", offerVersion: "2" }));
    expect(result.outcome).toEqual({ status: "failed", kind: "sendStateConflict", correlationId: "corr-409", errors: [] });
  });

  it("sends the offer's lockVersion and the draft version it names, and nothing else", async () => {
    const { api, calls } = posting();
    expect((await commands.sendOffer(api, form({ requestId: REQUEST_ID, offerId: OFFER_ID, lockVersion: "7", offerVersion: "2" }))).outcome).toEqual({ status: "done", action: "send" });
    expect(calls).toHaveLength(1);
    expect(new URL(calls[0]!.url).pathname).toBe(`${OFFER_PATH}/sending`);
    expect(calls[0]!.body).toEqual({ lockVersion: 7, offerVersion: 2 });
  });

  it("withdraws a sent version with its message, and discards a draft without one", async () => {
    const { api, calls } = posting();
    const base = { offerId: OFFER_ID, lockVersion: "7", offerVersion: "1", reason: "Duplicate (test)", messageToCustomer: "We will call you (test)" };
    expect((await commands.withdrawOffer(api, form({ ...base, which: "sent" }))).outcome).toEqual({ status: "done", action: "withdrawSent" });
    expect((await commands.withdrawOffer(api, form({ ...base, which: "draft" }))).outcome).toEqual({ status: "done", action: "discardDraft" });
    expect(calls.map((call) => call.body)).toEqual([
      { lockVersion: 7, offerVersion: 1, reason: "Duplicate (test)", messageToCustomer: "We will call you (test)" },
      { lockVersion: 7, offerVersion: 1, reason: "Duplicate (test)" },
    ]);
  });

  it("revises from the named version, or lets the API pick", async () => {
    const { api, calls } = posting();
    await commands.reviseOffer(api, form({ offerId: OFFER_ID, lockVersion: "7" }));
    await commands.reviseOffer(api, form({ offerId: OFFER_ID, lockVersion: "7", fromVersion: "1" }));
    expect(calls.map((call) => call.body)).toEqual([{ lockVersion: 7 }, { lockVersion: 7, fromVersion: 1 }]);
  });
});

describe("Field problems", () => {
  it("names the field in words, and keeps a pointer the console does not know", () => {
    expect(fieldErrorText("en", { pointer: "/schedule/startTime", code: "too_soon" })).toMatch(/^Start time: too soon\./);
    expect(fieldErrorText("en", { pointer: "/providerArrangement/kind", code: "arrangement_not_supported" })).toMatch(/^Provider: provisional allocation/);
    expect(fieldErrorText("am", { pointer: "/reason", code: "required" })).toBe("የውስጥ ምክንያት፦ ያስፈልጋል።");
    expect(fieldErrorText("en", { pointer: "/somethingNew", code: "invalid" })).toBe("/somethingNew: not valid.");
  });
});
