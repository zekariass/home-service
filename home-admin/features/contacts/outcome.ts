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
      /** invalidForm: refused by the console itself; marketChanged: the page was for another market. */
      readonly kind: ProblemKind | "invalidForm" | "marketChanged";
      readonly correlationId: string | null;
      readonly errors: readonly InputError[];
    };

export const IDLE: ActionOutcome = { status: "idle" };

export function failedOutcome(result: Extract<ApiResult<unknown>, { ok: false }>): ActionOutcome {
  return { status: "failed", kind: problemKind(result.problem), correlationId: result.correlationId, errors: result.problem.errors };
}

export function invalidFormOutcome(errors: readonly InputError[] = []): ActionOutcome {
  return { status: "failed", kind: "invalidForm", correlationId: null, errors };
}

export function refusedOutcome(kind: "forbidden" | "unavailable" | "marketChanged"): ActionOutcome {
  return { status: "failed", kind, correlationId: null, errors: [] };
}

/** The task changed or is no longer OPEN: the page is rendered again with its current state. */
export function refreshesPage(kind: string): boolean {
  return kind === "concurrentChange" || kind === "taskStateConflict";
}
