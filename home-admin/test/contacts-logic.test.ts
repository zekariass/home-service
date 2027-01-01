import { afterEach, describe, expect, it, vi } from "vitest";

import { contactAbilities, PERMISSIONS } from "@/features/contacts/access";
import { createCommunicationsApi } from "@/features/contacts/api";
import { completeTask, contactInput, logContact, reassignTask } from "@/features/contacts/commands";
import { loadMyTasks, loadPanel, panelParams, taskParams } from "@/features/contacts/load";
import { failedOutcome, IDLE, planAttempt, problemKind, refreshesPage, retryOwed, type ActionOutcome, type Attempt } from "@/features/contacts/outcome";
import { problemFrom } from "@/features/requests/api";
import { localInputValue, tomorrowAt } from "@/features/contacts/time";

import { contact, CUSTOMER_ID, RECORD, REQUEST_ID, STAFF_ID, task, TASK_ID, TIMELINE_PATH, timelineItem } from "./contacts-fixtures";
import { BASE, fakeFetch, form } from "./requests-fixtures";

/** 22:30 UTC on Friday 8 January 2027: already Saturday 9 January in Addis Ababa (UTC+3). */
const NOW = Date.parse("2027-01-08T22:30:00Z");
const KEY = "6f1c2a9e-0b7d-4c3e-9a51-2f8e7d6c5b4a";

afterEach(() => {
  vi.unstubAllEnvs();
});

describe("Follow-up tomorrow", () => {
  it.each([
    // The market's calendar day decides "tomorrow", not UTC's or the runner's.
    ["Africa/Addis_Ababa", "2027-01-10T06:00:00Z"],
    ["UTC", "2027-01-09T09:00:00Z"],
    ["America/New_York", "2027-01-09T14:00:00Z"],
    ["Pacific/Kiritimati", "2027-01-09T19:00:00Z"],
  ])("is 09:00 on the next day in %s", (timeZone, expected) => {
    expect(tomorrowAt(NOW, timeZone)).toEqual({ ok: true, instant: expected });
  });

  it("does not depend on the time zone the console runs in", () => {
    for (const runner of ["Pacific/Kiritimati", "America/Los_Angeles", "UTC"]) {
      vi.stubEnv("TZ", runner);
      expect(new Date(NOW).getTimezoneOffset(), runner).toBe(runner === "Pacific/Kiritimati" ? -840 : runner === "UTC" ? 0 : 480);
      expect(tomorrowAt(NOW, "Africa/Addis_Ababa")).toEqual({ ok: true, instant: "2027-01-10T06:00:00Z" });
    }
  });

  it("takes the offset in force tomorrow, across a daylight-saving change", () => {
    // Saturday 27 March 2027 in London (GMT); the clocks go forward on Sunday, so 09:00 is BST.
    expect(tomorrowAt(Date.parse("2027-03-27T12:00:00Z"), "Europe/London")).toEqual({ ok: true, instant: "2027-03-28T08:00:00Z" });
  });

  it("starts 'when it happened' at the render time in the market's zone", () => {
    expect(localInputValue(NOW, "Africa/Addis_Ababa")).toBe("2027-01-09T01:30");
    expect(localInputValue(NOW, "America/New_York")).toBe("2027-01-08T17:30");
  });

  it("is what a logged contact's follow-up asks for", () => {
    const errors: { pointer: string; code: string }[] = [];
    const input = contactInput(
      form({ recordType: RECORD.recordType, recordId: REQUEST_ID, channel: "PHONE", direction: "OUTBOUND", participant: `CUSTOMER:${CUSTOMER_ID}`, outcome: "CALL_BACK_REQUESTED", occurredAt: "2027-01-09T01:00", followUp: "tomorrow", nextAction: "Call back (test)" }),
      { now: NOW, timeZone: "Africa/Addis_Ababa" },
      errors,
    );
    expect(errors).toEqual([]);
    expect(input).toEqual({
      record: RECORD,
      channel: "PHONE",
      direction: "OUTBOUND",
      participant: { type: "CUSTOMER", id: CUSTOMER_ID },
      outcome: "CALL_BACK_REQUESTED",
      occurredAt: "2027-01-08T22:00:00Z",
      followUp: { nextAction: "Call back (test)", dueAt: "2027-01-10T06:00:00Z" },
    });
  });
});

describe("A retried attempt", () => {
  const zone = "Africa/Addis_Ababa";
  /** 23:59 on Friday 8 January in Addis Ababa, and two minutes later, past midnight. */
  const FIRST = Date.parse("2027-01-08T20:59:00Z");
  const RETRY = Date.parse("2027-01-08T21:01:00Z");
  const fields = { recordType: RECORD.recordType, recordId: REQUEST_ID, channel: "NOTE", summary: "x", occurredAt: "2027-01-08T23:50", followUp: "tomorrow", nextAction: "Call back (test)" };

  it("counts 'tomorrow' from when the attempt was first made, so a retry past midnight sends the same due time", () => {
    const first = contactInput(form({ ...fields, attemptedAt: String(FIRST) }), { now: FIRST, timeZone: zone }, []);
    const retry = contactInput(form({ ...fields, attemptedAt: String(FIRST) }), { now: RETRY, timeZone: zone }, []);
    expect(first?.followUp?.dueAt).toBe("2027-01-09T06:00:00Z");
    expect(retry?.followUp?.dueAt).toBe("2027-01-09T06:00:00Z");
    // Counted from the retry's own time, it would be a day later: a different request under the same key.
    expect(contactInput(form(fields), { now: RETRY, timeZone: zone }, [])?.followUp?.dueAt).toBe("2027-01-10T06:00:00Z");
  });

  it("uses the server's clock for an implausible attempt time", () => {
    for (const attemptedAt of [String(RETRY + 10 * 60 * 1000), String(RETRY - 2 * 24 * 60 * 60 * 1000), "soon"]) {
      expect(contactInput(form({ ...fields, attemptedAt }), { now: RETRY, timeZone: zone }, [])?.followUp?.dueAt, attemptedAt).toBe("2027-01-10T06:00:00Z");
    }
  });

  it("names its key in the outcome, and owes a retry only when the API may not have run it", async () => {
    const answers = [
      { status: 503, type: undefined, retryable: true },
      { status: 409, type: "idempotency-request-in-progress", retryable: true },
      { status: 429, type: undefined, retryable: true },
      { status: 422, type: "idempotency-key-reused", retryable: false },
      { status: 422, type: "invalid-input", retryable: false },
    ];
    for (const answer of answers) {
      const fake = fakeFetch([{ method: "POST", path: "/api/v1/admin/contacts", status: answer.status, body: { type: answer.type === undefined ? undefined : `urn:home-service:problem:${answer.type}`, status: answer.status, errors: [] } }]);
      const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
      const outcome = await logContact(api, form({ ...fields, idempotencyKey: KEY }), { now: FIRST, timeZone: zone });
      expect(outcome, `${answer.status} ${answer.type}`).toMatchObject({ status: "failed", attempt: KEY, retryable: answer.retryable });
    }
  });

  it("repeats an owed attempt unchanged, and starts a new one with a new key after a final answer", () => {
    const sent: Attempt = { key: KEY, fields: [["summary", "as sent"]] };
    const owed = failedOutcome({ ok: false, problem: problemFrom(503, null), correlationId: null }, KEY);
    const reused = failedOutcome({ ok: false, problem: problemFrom(422, { type: "urn:home-service:problem:idempotency-key-reused" }), correlationId: null }, KEY);
    const done: ActionOutcome = { status: "done", action: "logContact" };
    const edited = () => [["summary", "edited"]] as const;
    expect(retryOwed(sent, owed)).toBe(true);
    expect(planAttempt(sent, owed, edited, () => "other-key-0000000000")).toBe(sent);
    for (const final of [reused, done, IDLE]) {
      expect(retryOwed(sent, final)).toBe(false);
      expect(planAttempt(sent, final, edited, () => "other-key-0000000000")).toEqual({ key: "other-key-0000000000", fields: [["summary", "edited"]] });
    }
    // Another attempt's answer (an older key) owes this one nothing.
    expect(retryOwed({ ...sent, key: "another-key-00000000" }, owed)).toBe(false);
  });

  it("renders the page again after idempotency-key-reused, as after a task conflict", () => {
    expect(["keyReused", "concurrentChange", "taskStateConflict"].map(refreshesPage)).toEqual([true, true, true]);
    expect(["unavailable", "invalidInput"].map(refreshesPage)).toEqual([false, false]);
  });
});

describe("The log form", () => {
  const context = { now: NOW, timeZone: "Africa/Addis_Ababa" };
  const base = { recordType: RECORD.recordType, recordId: REQUEST_ID, occurredAt: "2027-01-09T01:00" };

  it("sends a note without a participant, direction or outcome, and requires its summary", () => {
    const errors: { pointer: string; code: string }[] = [];
    expect(contactInput(form({ ...base, channel: "NOTE", direction: "INBOUND", outcome: "REACHED", summary: "Internal note (test)" }), context, errors)).toEqual({
      record: RECORD,
      channel: "NOTE",
      occurredAt: "2027-01-08T22:00:00Z",
      summary: "Internal note (test)",
    });
    const missing: { pointer: string; code: string }[] = [];
    expect(contactInput(form({ ...base, channel: "NOTE" }), context, missing)).toBeNull();
    expect(missing).toEqual([{ pointer: "/summary", code: "summary_required" }]);
  });

  it("refuses a contact in the future, a missing participant, direction and outcome, and a follow-up without its next action or time", () => {
    const errors: { pointer: string; code: string }[] = [];
    expect(contactInput(form({ ...base, channel: "PHONE", occurredAt: "2027-01-09T02:00", followUp: "custom" }), context, errors)).toBeNull();
    expect(errors).toEqual([
      { pointer: "/occurredAt", code: "in_future" },
      { pointer: "/direction", code: "direction_required" },
      { pointer: "/participant", code: "participant_required" },
      { pointer: "/outcome", code: "outcome_required" },
      { pointer: "/followUp/nextAction", code: "required" },
      { pointer: "/followUp/dueAt", code: "required" },
    ]);
  });

  it("reads a custom follow-up time in the market's zone and refuses one that has passed", () => {
    const fields = { ...base, channel: "NOTE", summary: "x", followUp: "custom", nextAction: "Check (test)" };
    const errors: { pointer: string; code: string }[] = [];
    expect(contactInput(form({ ...fields, followUpAt: "2027-01-12T14:30" }), context, errors)?.followUp).toEqual({ nextAction: "Check (test)", dueAt: "2027-01-12T11:30:00Z" });
    const past: { pointer: string; code: string }[] = [];
    contactInput(form({ ...fields, followUpAt: "2027-01-09T01:00" }), context, past);
    expect(past).toEqual([{ pointer: "/followUp/dueAt", code: "due_in_past" }]);
  });

  it("logs with the form's Idempotency-Key in the header, and free text only in the body", async () => {
    const fake = fakeFetch([{ method: "POST", path: "/api/v1/admin/contacts", status: 201, body: contact({ followUpTaskId: TASK_ID }) }]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    const outcome = await logContact(api, form({ ...base, channel: "NOTE", summary: "Secret-ish summary (test)", idempotencyKey: KEY }), context);
    expect(outcome).toEqual({ status: "done", action: "logContact", followUpTaskCreated: true });
    expect(fake.calls[0]!.headers["Idempotency-Key"]).toBe(KEY);
    expect(fake.calls[0]!.headers["X-Market"]).toBe("ET");
    expect(fake.calls[0]!.url).toBe(`${BASE}/api/v1/admin/contacts`);
    expect(fake.calls[0]!.body).toMatchObject({ summary: "Secret-ish summary (test)" });
  });

  it("sends nothing without a valid Idempotency-Key", async () => {
    const fake = fakeFetch([]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await logContact(api, form({ ...base, channel: "NOTE", summary: "x" }), context)).toMatchObject({ status: "failed", kind: "invalidForm" });
    expect(fake.calls).toHaveLength(0);
  });
});

describe("Task commands", () => {
  it("completes with the lockVersion and the note, in the body", async () => {
    const fake = fakeFetch([{ method: "POST", path: /completion$/, status: 200, body: task({ status: "COMPLETED" }) }]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await completeTask(api, form({ taskId: TASK_ID, lockVersion: "3", note: "Done (test)" }))).toEqual({ status: "done", action: "completeTask" });
    expect(new URL(fake.calls[0]!.url).pathname).toBe(`/api/v1/admin/follow-up-tasks/${TASK_ID}/completion`);
    expect(fake.calls[0]!.body).toEqual({ lockVersion: 3, note: "Done (test)" });
  });

  it("answers 422 owner_not_eligible as a field problem of the new owner", async () => {
    const fake = fakeFetch([
      { method: "POST", path: /owner$/, status: 422, correlationId: "corr-422", body: { type: "urn:home-service:problem:invalid-input", status: 422, errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }] } },
    ]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await reassignTask(api, form({ taskId: TASK_ID, lockVersion: "3", ownerId: STAFF_ID }))).toEqual({
      status: "failed",
      attempt: null,
      kind: "invalidInput",
      retryable: false,
      correlationId: "corr-422",
      errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }],
    });
    expect(fake.calls[0]!.body).toEqual({ lockVersion: 3, ownerId: STAFF_ID });
  });

  it("refuses an owner that is not a staff user ID without calling the API", async () => {
    const fake = fakeFetch([]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await reassignTask(api, form({ taskId: TASK_ID, lockVersion: "3", ownerId: "someone" }))).toMatchObject({ kind: "invalidForm", errors: [{ pointer: "/ownerId", code: "invalid" }] });
    expect(fake.calls).toHaveLength(0);
  });

  it.each([
    [409, "urn:home-service:problem:follow-up-task-state-conflict", "taskStateConflict"],
    [409, "urn:home-service:problem:concurrent-change", "concurrentChange"],
    [409, "urn:home-service:problem:idempotency-request-in-progress", "inProgress"],
    [422, "urn:home-service:problem:idempotency-key-reused", "keyReused"],
    [404, null, "notFound"],
  ])("names a %i %s as %s", (status, type, kind) => {
    expect(problemKind({ status, type, errors: [] })).toBe(kind);
  });
});

describe("Loading", () => {
  const all = contactAbilities(Object.values(PERMISSIONS));

  it("loads one timeline page and one contacts page, with the cursors of the query string", async () => {
    const fake = fakeFetch([
      { method: "GET", path: TIMELINE_PATH, status: 200, body: { record: RECORD, items: [timelineItem()], nextCursor: "t2", relatedRecordsTruncated: true } },
      { method: "GET", path: "/api/v1/admin/contacts", status: 200, body: { items: [contact()] } },
    ]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    const state = await loadPanel(api, RECORD, panelParams({ timelineCursor: "t1", contactsCursor: "c1" }), all);
    expect(state.timeline).toMatchObject({ kind: "loaded", nextCursor: "t2", relatedRecordsTruncated: true });
    expect(state.contacts).toMatchObject({ kind: "loaded", nextCursor: null });
    const urls = fake.calls.map((call) => new URL(call.url));
    expect(urls.map((url) => url.pathname + url.search)).toEqual([`${TIMELINE_PATH}?cursor=t1`, `/api/v1/admin/contacts?recordType=booking.request&recordId=${REQUEST_ID}&cursor=c1`]);
  });

  it("asks for nothing the staff member may not see", async () => {
    const fake = fakeFetch([]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await loadPanel(api, RECORD, panelParams({}), contactAbilities([]))).toEqual({ timeline: null, contacts: null });
    expect(fake.calls).toHaveLength(0);
  });

  it("lists the signed-in staff member's own tasks, by their ID from getCurrentPrincipal", async () => {
    const fake = fakeFetch([
      { method: "GET", path: "/api/v1/auth/me", status: 200, body: { principalType: "STAFF", id: STAFF_ID, authenticatedAt: "2027-01-08T08:00:00Z", authenticationMethods: ["mfa"], permissions: [] } },
      { method: "GET", path: "/api/v1/admin/follow-up-tasks", status: 200, body: { items: [task({ overdue: true })], nextCursor: "n2" } },
    ]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await loadMyTasks(api, taskParams({ overdue: "true" }))).toMatchObject({ kind: "loaded", nextCursor: "n2" });
    expect(new URL(fake.calls[1]!.url).search).toBe(`?ownerId=${STAFF_ID}&overdue=true`);
  });

  it("lists nothing for a principal that is not staff", async () => {
    const fake = fakeFetch([{ method: "GET", path: "/api/v1/auth/me", status: 200, body: { principalType: "CUSTOMER", id: CUSTOMER_ID, authenticatedAt: "2027-01-08T08:00:00Z", authenticationMethods: ["otp"], permissions: [] } }]);
    const api = createCommunicationsApi({ baseUrl: BASE, market: "ET", fetch: fake.fetch });
    expect(await loadMyTasks(api, taskParams({}))).toMatchObject({ kind: "failed", status: 403 });
    expect(fake.calls).toHaveLength(1);
  });

  it("keeps only the API's cursors from the query string", () => {
    expect(panelParams({ timelineCursor: "abc", contactsCursor: "x y" })).toEqual({ timelineCursor: "abc", contactsCursor: null });
  });
});
