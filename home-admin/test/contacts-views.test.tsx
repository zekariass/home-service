import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { contactAbilities, PERMISSIONS } from "@/features/contacts/access";
import type { ServerAction } from "@/features/contacts/ActionForm";
import { ContactPanel } from "@/features/contacts/ContactPanel";
import { panelParams, taskParams, type PanelState, type TasksState } from "@/features/contacts/load";
import { MyTasksView } from "@/features/contacts/MyTasksView";
import { IDLE } from "@/features/contacts/outcome";
import { ProblemBanner } from "@/features/contacts/ui";

import { contact, CUSTOMER_ID, RECORD, REQUEST_ID, task, timelineItem } from "./contacts-fixtures";

const action: ServerAction = async () => IDLE;
const market = { code: "ET", timeZone: "Africa/Addis_Ababa" };
const everything = contactAbilities(Object.values(PERMISSIONS));
const viewer = contactAbilities([PERMISSIONS.viewContacts, PERMISSIONS.viewTimelines]);

const loaded = (overrides: Partial<PanelState> = {}): PanelState => ({
  timeline: { kind: "loaded", items: [timelineItem()], nextCursor: null, relatedRecordsTruncated: false },
  contacts: { kind: "loaded", items: [contact()], nextCursor: null },
  ...overrides,
});

function panel(state: PanelState, abilities = everything, search: Record<string, string> = {}, locale: "en" | "am" = "en") {
  return renderToStaticMarkup(
    <ContactPanel
      locale={locale}
      record={RECORD}
      market={market}
      abilities={abilities}
      state={state}
      params={panelParams(search)}
      basePath={`/requests/${REQUEST_ID}`}
      participants={[{ type: "CUSTOMER", id: CUSTOMER_ID }]}
      occurredAtDefault="2027-01-08T11:00"
      logContact={action}
    />,
  );
}

function tasks(state: TasksState, abilities = everything) {
  return renderToStaticMarkup(
    <MyTasksView locale="en" marketName="Ethiopia" market="ET" params={taskParams({})} state={state} abilities={abilities} actions={{ complete: action, reassign: action }} />,
  );
}

describe("Record timeline", () => {
  it("shows each event's codes translated where the contract names them, with the time in the market's zone", () => {
    const html = panel(loaded());
    expect(html).toContain("Status · SUBMITTED");
    expect(html).toContain("submit: DRAFT → SUBMITTED");
    expect(html).toContain("Jan 8, 2027, 11:05 (Africa/Addis_Ababa) · customer");
    expect(html).toContain("Source: website");
  });

  it("shows a contact event by channel, direction and outcome, never a summary", () => {
    const html = panel(loaded({ timeline: { kind: "loaded", items: [timelineItem({ kind: "CONTACT", event: undefined, fromStatus: undefined, toStatus: undefined, source: undefined, actorType: "STAFF", channel: "WHATSAPP", direction: "INBOUND", outcome: "REACHED" })], nextCursor: null, relatedRecordsTruncated: false } }));
    expect(html).toContain("Contact logged");
    expect(html).toContain("Inbound · WhatsApp · Reached");
    const noOutcome = panel(loaded({ timeline: { kind: "loaded", items: [timelineItem({ kind: "CONTACT", event: undefined, fromStatus: undefined, toStatus: undefined, source: undefined, actorType: "STAFF", channel: "NOTE", direction: undefined, outcome: undefined })], nextCursor: null, relatedRecordsTruncated: false } }));
    expect(noOutcome).toContain("Internal · Internal note</p>");
    expect(noOutcome).not.toContain("—");
  });

  it("says a page is empty, not the record, when older pages follow", () => {
    const html = panel(loaded({ timeline: { kind: "loaded", items: [], nextCursor: "t2", relatedRecordsTruncated: false }, contacts: { kind: "loaded", items: [], nextCursor: "c2" } }));
    expect(html).toContain("No events on this page. Older events may follow.");
    expect(html).not.toContain("Nothing has happened on this record yet.");
    expect(html).toContain(`href="/requests/${REQUEST_ID}?timelineCursor=t2"`);
    expect(html).toContain("No contacts on this page. Older contacts may follow.");
    expect(html).not.toContain("No contacts have been logged on this record yet.");
    expect(html).toContain(`href="/requests/${REQUEST_ID}?contactsCursor=c2"`);
    const last = panel(loaded({ timeline: { kind: "loaded", items: [], nextCursor: null, relatedRecordsTruncated: false } }));
    expect(last).toContain("Nothing has happened on this record yet.");
  });

  it("marks a reason that was given but is not a code, and shows a code reason as it is", () => {
    const html = panel(
      loaded({
        timeline: { kind: "loaded", items: [timelineItem({ id: "01a2c100-0000-7000-8000-000000000201", reasonGiven: true }), timelineItem({ reasonCode: "customer-request" })], nextCursor: null, relatedRecordsTruncated: false },
      }),
    );
    expect(html).toContain("A reason was given (free text is not shown on the timeline)");
    expect(html).toContain("Reason: customer-request");
    expect(panel(loaded())).not.toContain("A reason was given");
  });

  it("says when older related records are left out", () => {
    expect(panel(loaded())).not.toContain("Older related records are not shown");
    expect(panel(loaded({ timeline: { kind: "loaded", items: [], nextCursor: null, relatedRecordsTruncated: true } }))).toContain("Older related records are not shown");
  });

  it("pages older with the API's cursor and back to the newest, keeping the contact list's page", () => {
    const first = panel(loaded({ timeline: { kind: "loaded", items: [timelineItem()], nextCursor: "t2", relatedRecordsTruncated: false } }), everything, { contactsCursor: "c2" });
    expect(first).toContain(`href="/requests/${REQUEST_ID}?timelineCursor=t2&amp;contactsCursor=c2">Older events</a>`);
    expect(first).not.toContain(`href="/requests/${REQUEST_ID}?contactsCursor=c2">Back to the newest</a>`);
    const second = panel(loaded(), everything, { timelineCursor: "t2", contactsCursor: "c2" });
    expect(second).not.toContain("Older events");
    expect(second).toContain(`href="/requests/${REQUEST_ID}?timelineCursor=t2">Back to the newest</a>`);
    expect(second).toContain(`href="/requests/${REQUEST_ID}?contactsCursor=c2">Back to the newest</a>`);
  });

  it("shows the API's refusal with its reference", () => {
    expect(panel(loaded({ timeline: { kind: "failed", status: 404, correlationId: "corr-404" } }))).toContain("Error reference corr-404");
  });
});

describe("Contact panel", () => {
  it("lists the contacts with their outcome and summary", () => {
    const html = panel(loaded({ contacts: { kind: "loaded", items: [contact({ followUpTaskId: "01a2c100-0000-7000-8000-0000000000e1" })], nextCursor: null } }));
    expect(html).toContain("Outbound Phone call · customer");
    expect(html).toContain("Call back requested");
    expect(html).toContain("Asked to be called back about the visit time (test).");
    expect(html).toContain("A follow-up task was created with this contact.");
    expect(html).toContain("phone-brand-sm.svg");
  });

  it("shows no phone mark for a note", () => {
    const html = panel(loaded({ contacts: { kind: "loaded", items: [contact({ channel: "NOTE", direction: undefined, participant: undefined, outcome: undefined })], nextCursor: null } }));
    expect(html).toContain("Internal note</p>");
    expect(html).not.toContain("phone-brand-sm.svg");
  });

  it("offers Log a contact with communications.record-contacts", () => {
    const html = panel(loaded());
    expect(html).toContain("Log a contact");
    expect(html).toContain('name="channel"');
    expect(html).toContain("Tomorrow at 09:00 (Africa/Addis_Ababa)");
    expect(html).not.toContain('name="idempotencyKey"');
  });

  it("hides Log a contact without communications.record-contacts", () => {
    const html = panel(loaded(), viewer);
    expect(html).not.toContain("Log a contact");
    expect(html).not.toContain("<form");
    expect(html).toContain("You can see this record&#x27;s contacts but not log new ones.");
  });

  it("hides the timeline without communications.view-timelines, and the contacts without communications.view-contacts", () => {
    const withoutTimeline = panel({ timeline: null, contacts: loaded().contacts }, contactAbilities([PERMISSIONS.viewContacts]));
    expect(withoutTimeline).not.toContain("Status timeline");
    expect(withoutTimeline).toContain("Communication log");
    const timelineOnly = panel({ timeline: loaded().timeline, contacts: null }, contactAbilities([PERMISSIONS.viewTimelines, PERMISSIONS.recordContacts]));
    expect(timelineOnly).toContain("Status timeline");
    expect(timelineOnly).not.toContain("Communication log");
    expect(timelineOnly).not.toContain("Log a contact");
    expect(panel({ timeline: null, contacts: null }, contactAbilities([]))).toBe("");
  });

  it("is translated into Amharic", () => {
    const html = panel(loaded(), everything, {}, "am");
    expect(html).toContain("የግንኙነት ፓነል");
    expect(html).not.toContain("Contact panel");
  });
});

describe("My follow-up tasks", () => {
  it("lists the tasks in the API's order, overdue ones marked in words, due times in the task's zone", () => {
    const html = tasks({ kind: "loaded", items: [task({ overdue: true }), task({ id: "01a2c100-0000-7000-8000-0000000000e2", nextAction: "Second (test)" })], nextCursor: null });
    expect(html.indexOf("Overdue</span>")).toBeLessThan(html.indexOf("Second (test)"));
    expect(html).toContain("Due Jan 9, 2027, 09:00 (Africa/Addis_Ababa)");
    expect(html).toContain(`href="/requests/${REQUEST_ID}"`);
  });

  it("offers complete and reassign with communications.record-contacts", () => {
    const html = tasks({ kind: "loaded", items: [task()], nextCursor: null });
    expect(html).toContain("Mark as done");
    expect(html).toContain("Reassign");
    expect(html).toContain('name="lockVersion" value="3"');
  });

  it("hides complete and reassign without communications.record-contacts", () => {
    const html = tasks({ kind: "loaded", items: [task()], nextCursor: null }, contactAbilities([PERMISSIONS.viewContacts]));
    expect(html).not.toContain("Mark as done");
    expect(html).not.toContain("<form");
    expect(html).toContain("You can see your tasks but not complete or reassign them.");
  });

  it("shows the empty state and a refused load", () => {
    expect(tasks({ kind: "loaded", items: [], nextCursor: null })).toContain("No open follow-up tasks");
    // An empty page with more after it is not "no tasks": it says so and offers the next page.
    const page = tasks({ kind: "loaded", items: [], nextCursor: "n2" });
    expect(page).not.toContain("No open follow-up tasks");
    expect(page).toContain("No tasks on this page. More may follow on the next page.");
    expect(page).toContain("cursor=n2");
    expect(tasks({ kind: "failed", status: 403, correlationId: "corr-403" })).toContain("Error reference corr-403");
  });

  it("names owner_not_eligible in words", () => {
    const html = renderToStaticMarkup(<ProblemBanner locale="en" outcome={{ status: "failed", attempt: null, kind: "invalidInput", retryable: false, correlationId: "corr-422", errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }] }} />);
    expect(html).toContain("New owner: this staff member cannot own the task.");
    expect(html).toContain("corr-422");
  });
});
