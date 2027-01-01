import { localTimeToUtc } from "@/features/catalogue/time";
import { UUID } from "@/features/requests/api";

import {
  CHANNELS,
  DIRECTIONS,
  IDEMPOTENCY_KEY,
  isRecordType,
  OUTCOMES,
  type CommunicationsApi,
  type ContactChannel,
  type ContactDirection,
  type ContactInput,
  type ContactOutcome,
  type ContactParticipant,
  type InputError,
} from "./api";
import { failedOutcome, invalidFormOutcome, type ActionOutcome } from "./outcome";
import { tomorrowAt } from "./time";

/*
 * The screens' state changes, from a submitted form to the API call (communications.yaml staff
 * operations). The server actions (app/(console)/follow-up-tasks/actions.ts) check the session,
 * the permissions and the market, then run these. Free texts are trimmed; none of them is ever
 * logged or put in a URL.
 */

type Fields = Pick<FormData, "get">;

const LOCK = /^[0-9]{1,15}$/;

/** Text limits from the contract's schemas (ContactSummary, FollowUpNextAction, the completion note). */
export const LIMITS = { summary: 1000, nextAction: 200, note: 500 } as const;

/** The follow-up choices of the log form: none, "tomorrow at 09:00" in the market's zone, or a typed time. */
export const FOLLOW_UP_CHOICES = ["none", "tomorrow", "custom"] as const;
export const FOLLOW_UP_TIME = "09:00";

function text(fields: Fields, name: string): string {
  const value = fields.get(name);
  return typeof value === "string" ? value.trim() : "";
}

function limited(value: string, max: number, pointer: string, errors: InputError[], required: string | null): string | undefined {
  if (value.length === 0) {
    if (required !== null) errors.push({ pointer, code: required });
    return undefined;
  }
  if (value.length > max) errors.push({ pointer, code: "too_long" });
  return value;
}

/** What the log form's participant select holds: `CUSTOMER:<id>`, `PROVIDER:<id>` or `OTHER`. */
export function participantValue(participant: ContactParticipant): string {
  return participant.id === undefined ? participant.type : `${participant.type}:${participant.id}`;
}

function participantFrom(value: string): ContactParticipant | null {
  if (value === "OTHER") return { type: "OTHER" };
  const [type, id] = value.split(":");
  if ((type === "CUSTOMER" || type === "PROVIDER") && id !== undefined && UUID.test(id)) return { type, id };
  return null;
}

export interface LogContext {
  /** The server's clock when the form was submitted. */
  readonly now: number;
  /** The market's IANA time zone, in which "tomorrow" and the typed times are read. */
  readonly timeZone: string;
}

/** How far the browser's clock may be ahead of the server's, and how old a retried attempt may be. */
export const ATTEMPT_SKEW_MS = 5 * 60 * 1000;
export const ATTEMPT_MAX_AGE_MS = 24 * 60 * 60 * 1000;

/**
 * The time "tomorrow" is counted from: when the attempt was first made (`attemptedAt`, which the
 * form sets once per attempt and repeats on every retry of it), so a retry after midnight sends
 * the same due time as the first try and the API sees the same request. Without it, or when it is
 * implausible (a browser clock well ahead, or an attempt older than a day), the server's clock.
 */
export function followUpBase(fields: Fields, now: number): number {
  const sent = text(fields, "attemptedAt");
  const at = /^[0-9]{1,15}$/.test(sent) ? Number.parseInt(sent, 10) : Number.NaN;
  return Number.isFinite(at) && at <= now + ATTEMPT_SKEW_MS && at >= now - ATTEMPT_MAX_AGE_MS ? at : now;
}

/**
 * The contact to log (ContactInput) from the log form, or the problems the console found itself.
 * Every channel but NOTE needs a participant, a direction and an outcome; a NOTE has none of them
 * and needs a summary. A follow-up needs its next action and a due time.
 */
export function contactInput(fields: Fields, { now, timeZone }: LogContext, errors: InputError[]): ContactInput | null {
  const recordType = text(fields, "recordType");
  const recordId = text(fields, "recordId");
  if (!isRecordType(recordType) || !UUID.test(recordId)) return null;
  const channel = text(fields, "channel") as ContactChannel;
  if (!CHANNELS.includes(channel)) errors.push({ pointer: "/channel", code: "required" });
  const occurred = localTimeToUtc(text(fields, "occurredAt"), timeZone);
  if (!occurred.ok) errors.push({ pointer: "/occurredAt", code: occurred.problem === "invalid" ? "required" : occurred.problem });
  else if (Date.parse(occurred.instant) > now) errors.push({ pointer: "/occurredAt", code: "in_future" });
  const note = channel === "NOTE";
  const summary = limited(text(fields, "summary"), LIMITS.summary, "/summary", errors, note ? "summary_required" : null);
  let direction: ContactDirection | undefined;
  let participant: ContactParticipant | undefined;
  let outcome: ContactOutcome | undefined;
  if (!note) {
    direction = text(fields, "direction") as ContactDirection;
    if (!DIRECTIONS.includes(direction)) errors.push({ pointer: "/direction", code: "direction_required" });
    participant = participantFrom(text(fields, "participant")) ?? undefined;
    if (participant === undefined) errors.push({ pointer: "/participant", code: "participant_required" });
    outcome = text(fields, "outcome") as ContactOutcome;
    if (!OUTCOMES.includes(outcome)) errors.push({ pointer: "/outcome", code: "outcome_required" });
  }
  const choice = text(fields, "followUp");
  let followUp: ContactInput["followUp"];
  if (choice === "tomorrow" || choice === "custom") {
    const nextAction = limited(text(fields, "nextAction"), LIMITS.nextAction, "/followUp/nextAction", errors, "required");
    const due = choice === "tomorrow" ? tomorrowAt(followUpBase(fields, now), timeZone, FOLLOW_UP_TIME) : localTimeToUtc(text(fields, "followUpAt"), timeZone);
    if (!due.ok) errors.push({ pointer: "/followUp/dueAt", code: due.problem === "invalid" ? "required" : due.problem });
    else if (Date.parse(due.instant) <= now) errors.push({ pointer: "/followUp/dueAt", code: "due_in_past" });
    if (nextAction !== undefined && due.ok) followUp = { nextAction, dueAt: due.instant };
  } else if (choice !== "none" && choice !== "") {
    errors.push({ pointer: "/followUp", code: "invalid" });
  }
  if (errors.length > 0 || !occurred.ok) return null;
  const input: ContactInput = { record: { recordType, recordId }, channel, occurredAt: occurred.instant };
  if (direction !== undefined) input.direction = direction;
  if (participant !== undefined) input.participant = participant;
  if (outcome !== undefined) input.outcome = outcome;
  if (summary !== undefined) input.summary = summary;
  if (followUp !== undefined) input.followUp = followUp;
  return input;
}

/**
 * Logs a contact (logAdminContact), with the form's Idempotency-Key: the browser repeats the key
 * and the values, unchanged, on every retry the outcome says is owed (outcome.ts `retryOwed`), and
 * makes a new one after any final answer, so a retry after a lost answer never logs it twice.
 */
export async function logContact(api: CommunicationsApi, fields: Fields, context: LogContext): Promise<ActionOutcome> {
  const key = text(fields, "idempotencyKey");
  if (!IDEMPOTENCY_KEY.test(key)) return invalidFormOutcome();
  const errors: InputError[] = [];
  const input = contactInput(fields, context, errors);
  if (input === null) return invalidFormOutcome(errors, key);
  const result = await api.logContact(input, key);
  if (!result.ok) return failedOutcome(result, key);
  return { status: "done", action: "logContact", followUpTaskCreated: result.data.followUpTaskId !== undefined };
}

function taskLock(fields: Fields): { taskId: string; lockVersion: number } | null {
  const taskId = text(fields, "taskId");
  const lock = text(fields, "lockVersion");
  return UUID.test(taskId) && LOCK.test(lock) ? { taskId, lockVersion: Number.parseInt(lock, 10) } : null;
}

/** OPEN to COMPLETED, with an optional note (completeAdminFollowUpTask). */
export async function completeTask(api: CommunicationsApi, fields: Fields): Promise<ActionOutcome> {
  const lock = taskLock(fields);
  if (lock === null) return invalidFormOutcome();
  const errors: InputError[] = [];
  const note = limited(text(fields, "note"), LIMITS.note, "/note", errors, null);
  if (errors.length > 0) return invalidFormOutcome(errors);
  const result = await api.completeTask(lock.taskId, note === undefined ? { lockVersion: lock.lockVersion } : { lockVersion: lock.lockVersion, note });
  return result.ok ? { status: "done", action: "completeTask" } : failedOutcome(result);
}

/** Gives the OPEN task to another staff user (reassignAdminFollowUpTask); 422 owner_not_eligible otherwise. */
export async function reassignTask(api: CommunicationsApi, fields: Fields): Promise<ActionOutcome> {
  const lock = taskLock(fields);
  if (lock === null) return invalidFormOutcome();
  const ownerId = text(fields, "ownerId").toLowerCase();
  if (!UUID.test(ownerId)) return invalidFormOutcome([{ pointer: "/ownerId", code: ownerId === "" ? "required" : "invalid" }]);
  const result = await api.reassignTask(lock.taskId, { lockVersion: lock.lockVersion, ownerId });
  return result.ok ? { status: "done", action: "reassignTask" } : failedOutcome(result);
}
