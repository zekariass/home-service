import type { ApiResult, InputError, ProblemInfo } from "./api";

const URN = "urn:home-service:problem:";

/**
 * Every problem the contact log and task operations answer with (communications.yaml
 * ContactLogConflict and ContactLogInvalidInput, shared.yaml's and identity.yaml's 400, 401, 403
 * and 404), as the kind of message the screen shows. The API's `title` and `detail` are
 * developer-facing English and never shown.
 */
export type ProblemKind =
  | "concurrentChange"
  | "taskStateConflict"
  | "inProgress"
  | "keyReused"
  | "invalidInput"
  | "unprocessable"
  | "badRequest"
  | "unauthorized"
  | "forbidden"
  | "notFound"
  | "conflict"
  | "tooManyRequests"
  | "unavailable";

export function problemKind(problem: ProblemInfo): ProblemKind {
  const type = problem.type?.startsWith(URN) === true ? problem.type.slice(URN.length) : null;
  switch (problem.status) {
    case 400:
      return "badRequest";
    case 401:
      return "unauthorized";
    case 403:
      return "forbidden";
    case 404:
      return "notFound";
    case 409:
      if (type === "concurrent-change") return "concurrentChange";
      if (type === "follow-up-task-state-conflict") return "taskStateConflict";
      if (type === "idempotency-request-in-progress") return "inProgress";
      return "conflict";
    case 422:
      if (type === "idempotency-key-reused") return "keyReused";
      return problem.errors.length > 0 ? "invalidInput" : "unprocessable";
    case 429:
      return "tooManyRequests";
    default:
      return "unavailable";
  }
}

/** The staff actions of the screens, named for the confirmation shown after one. */
export type ContactAction = "logContact" | "completeTask" | "reassignTask";

/** What a server action of the screens tells the form that started it. */
export type ActionOutcome =
  | { readonly status: "idle" }
  | { readonly status: "done"; readonly action: ContactAction; readonly followUpTaskCreated?: boolean }
  | {
      readonly status: "failed";
      /** The Idempotency-Key the action was sent with (null without one), so a form knows its own answer. */
      readonly attempt: string | null;
      /** invalidForm: refused by the console itself; marketChanged: the page was for another market. */
      readonly kind: ProblemKind | "invalidForm" | "marketChanged";
      /** Whether the API may not have run the action yet, so the same request is to be sent again unchanged. */
      readonly retryable: boolean;
      readonly correlationId: string | null;
      readonly errors: readonly InputError[];
    };

export const IDLE: ActionOutcome = { status: "idle" };

/** Unreachable, 5xx, 429 and idempotency-request-in-progress: the outcome is not known yet. */
export function isRetryable(kind: ProblemKind): boolean {
  return kind === "unavailable" || kind === "tooManyRequests" || kind === "inProgress";
}

export function failedOutcome(result: Extract<ApiResult<unknown>, { ok: false }>, attempt: string | null = null): ActionOutcome {
  const kind = problemKind(result.problem);
  return { status: "failed", attempt, kind, retryable: isRetryable(kind), correlationId: result.correlationId, errors: result.problem.errors };
}

export function invalidFormOutcome(errors: readonly InputError[] = [], attempt: string | null = null): ActionOutcome {
  return { status: "failed", attempt, kind: "invalidForm", retryable: false, correlationId: null, errors };
}

/** Refused by the console before anything was sent: the same request would be refused again. */
export function refusedOutcome(kind: "forbidden" | "unavailable" | "marketChanged"): ActionOutcome {
  return { status: "failed", attempt: null, kind, retryable: false, correlationId: null, errors: [] };
}

/**
 * The page is rendered again with its current state: the task changed or is no longer OPEN, or
 * the contact's Idempotency-Key was already used for another contact (so the earlier attempt may
 * have been logged, and the log shows whether it was).
 */
export function refreshesPage(kind: string): boolean {
  return kind === "concurrentChange" || kind === "taskStateConflict" || kind === "keyReused";
}

/** One attempt at logging a contact: its Idempotency-Key and the form values it was sent with. */
export interface Attempt {
  readonly key: string;
  readonly fields: readonly (readonly [string, string])[];
}

/**
 * Whether the last attempt is owed a retry with the same key (its answer says the API may not
 * have run it, or is still running it). While it is owed, the form's values are frozen and a
 * retry repeats the attempt exactly (communications.yaml: the key is repeated on every retry of
 * one intended action), so the API logs the contact at most once. The same pattern as
 * features/catalogue/outcome.ts.
 */
export function retryOwed(attempt: Attempt | null, outcome: ActionOutcome): boolean {
  return attempt !== null && outcome.status === "failed" && outcome.retryable && outcome.attempt === attempt.key;
}

/**
 * The next attempt when the user submits: the owed attempt again, unchanged, or else a new one
 * with a new key and the values submitted. After a final answer (success, or a refusal the API
 * keeps for that key) the old key would replay that answer or be refused as reused.
 */
export function planAttempt(previous: Attempt | null, outcome: ActionOutcome, submitted: () => Attempt["fields"], generate: () => string): Attempt {
  if (previous !== null && retryOwed(previous, outcome)) return previous;
  return { key: generate(), fields: submitted() };
}
