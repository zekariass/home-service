import type { Contact, FollowUpTask, TimelineItem } from "@/features/contacts/api";

/*
 * Test data for the contact panel and the follow-up tasks, after communications.yaml's examples
 * (P1.G0-C). Records name people only by ID; every summary and next action is obviously fake.
 */

export const REQUEST_ID = "01a2c100-0000-7000-8000-000000000001";
export const CUSTOMER_ID = "01a2c100-0000-7000-8000-0000000000c1";
export const STAFF_ID = "01a2c100-0000-7000-8000-0000000000f1";
export const OTHER_STAFF_ID = "01a2c100-0000-7000-8000-0000000000f2";
export const TASK_ID = "01a2c100-0000-7000-8000-0000000000e1";
export const CONTACT_ID = "01a2c100-0000-7000-8000-0000000000a1";
export const RECORD = { recordType: "booking.request", recordId: REQUEST_ID } as const;
export const TIMELINE_PATH = `/api/v1/admin/timelines/booking.request/${REQUEST_ID}`;

export function timelineItem(overrides: Partial<TimelineItem> = {}): TimelineItem {
  return {
    id: "01a2c100-0000-7000-8000-000000000101",
    kind: "STATUS",
    occurredAt: "2027-01-08T08:05:00Z",
    record: RECORD,
    actorType: "CUSTOMER",
    event: "submit",
    fromStatus: "DRAFT",
    toStatus: "SUBMITTED",
    source: "website",
    ...overrides,
  };
}

export function contact(overrides: Partial<Contact> = {}): Contact {
  return {
    id: CONTACT_ID,
    record: RECORD,
    channel: "PHONE",
    direction: "OUTBOUND",
    participant: { type: "CUSTOMER", id: CUSTOMER_ID },
    outcome: "CALL_BACK_REQUESTED",
    occurredAt: "2027-01-08T08:40:00Z",
    recordedAt: "2027-01-08T08:41:00Z",
    recordedBy: STAFF_ID,
    summary: "Asked to be called back about the visit time (test).",
    ...overrides,
  };
}

export function task(overrides: Partial<FollowUpTask> = {}): FollowUpTask {
  return {
    id: TASK_ID,
    record: RECORD,
    nextAction: "Call back to confirm the new time (test)",
    dueAt: "2027-01-09T06:00:00Z",
    timeZone: "Africa/Addis_Ababa",
    ownerId: STAFF_ID,
    status: "OPEN",
    overdue: false,
    createdAt: "2027-01-08T08:41:00Z",
    createdByType: "STAFF",
    createdBy: STAFF_ID,
    lockVersion: 3,
    ...overrides,
  };
}
