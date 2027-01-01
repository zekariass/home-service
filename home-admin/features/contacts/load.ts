import type { ContactAbilities } from "./access";
import { CURSOR, type ApiResult, type CommunicationsApi, type Contact, type FollowUpTask, type RecordRef, type TimelineItem } from "./api";

/*
 * The data of the contact panel and the "My follow-up tasks" page, loaded through the feature's
 * client and handed to the views as states. The pages do the request-time work; these functions
 * only call the API, so the tests run them with a fake `fetch`.
 */

export type Failure = { readonly kind: "failed"; readonly status: number | null; readonly correlationId: string | null };

function failure(result: Extract<ApiResult<unknown>, { ok: false }>): Failure {
  return { kind: "failed", status: result.problem.status, correlationId: result.correlationId };
}

function cursorOf(next: string | undefined): string | null {
  return next !== undefined && CURSOR.test(next) ? next : null;
}

type SearchParams = Readonly<Record<string, string | string[] | undefined>>;

function single(value: string | string[] | undefined): string | null {
  const text = Array.isArray(value) ? value[0] : value;
  return text !== undefined && CURSOR.test(text) ? text : null;
}

/** The panel's page positions in the record page's query string: only the API's opaque cursors. */
export interface PanelParams {
  readonly timelineCursor: string | null;
  readonly contactsCursor: string | null;
}

export function panelParams(searchParams: SearchParams): PanelParams {
  return { timelineCursor: single(searchParams.timelineCursor), contactsCursor: single(searchParams.contactsCursor) };
}

export type TimelineState =
  | Failure
  | { readonly kind: "loaded"; readonly items: readonly TimelineItem[]; readonly nextCursor: string | null; readonly relatedRecordsTruncated: boolean };

export type ContactsState = Failure | { readonly kind: "loaded"; readonly items: readonly Contact[]; readonly nextCursor: string | null };

export interface PanelState {
  /** Null: the staff member may not see the timeline (communications.view-timelines). */
  readonly timeline: TimelineState | null;
  /** Null: the staff member may not see contacts (communications.view-contacts). */
  readonly contacts: ContactsState | null;
}

/** One page of the record's timeline and one of its contacts, each only if the staff member may see it. */
export async function loadPanel(api: CommunicationsApi, record: RecordRef, params: PanelParams, abilities: ContactAbilities): Promise<PanelState> {
  const [timeline, contacts] = await Promise.all([
    abilities.viewTimelines ? api.getTimeline(record, params.timelineCursor ?? undefined) : null,
    abilities.viewContacts ? api.listContacts(record, params.contactsCursor ?? undefined) : null,
  ]);
  return {
    timeline:
      timeline === null
        ? null
        : timeline.ok
          ? { kind: "loaded", items: timeline.data.items, nextCursor: cursorOf(timeline.data.nextCursor), relatedRecordsTruncated: timeline.data.relatedRecordsTruncated === true }
          : failure(timeline),
    contacts: contacts === null ? null : contacts.ok ? { kind: "loaded", items: contacts.data.items, nextCursor: cursorOf(contacts.data.nextCursor) } : failure(contacts),
  };
}

/** The task list's query string: only overdue ones, and the API's cursor. */
export interface TaskParams {
  readonly overdue: boolean;
  readonly cursor: string | null;
}

export function taskParams(searchParams: SearchParams): TaskParams {
  const overdue = Array.isArray(searchParams.overdue) ? searchParams.overdue[0] : searchParams.overdue;
  return { overdue: overdue === "true", cursor: single(searchParams.cursor) };
}

export type TasksState = Failure | { readonly kind: "loaded"; readonly items: readonly FollowUpTask[]; readonly nextCursor: string | null };

/**
 * The signed-in staff member's OPEN tasks (listAdminFollowUpTasks with `ownerId`, communications.yaml:
 * "Admin's my tasks passes the signed-in staff user's own ID"), earliest due first, so overdue ones
 * come first. The ID comes from identity's getCurrentPrincipal; a principal that is not staff is
 * answered as forbidden, and nothing is listed.
 */
export async function loadMyTasks(api: CommunicationsApi, params: TaskParams): Promise<TasksState> {
  const principal = await api.currentPrincipal();
  if (!principal.ok) return failure(principal);
  if (principal.data.principalType !== "STAFF") return { kind: "failed", status: 403, correlationId: principal.correlationId };
  const result = await api.listTasks({ ownerId: principal.data.id, overdue: params.overdue || undefined, cursor: params.cursor ?? undefined });
  if (!result.ok) return failure(result);
  return { kind: "loaded", items: result.data.items, nextCursor: cursorOf(result.data.nextCursor) };
}
