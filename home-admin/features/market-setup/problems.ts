import type { ProblemInfo } from "./api";

const URN = "urn:home-service:problem:";

/**
 * Every problem the market set-up operations can answer with (markets.yaml MarketSetupConflict,
 * MarketSetupInvalidInput, GoLiveConflict and GoLiveForbidden; shared.yaml and identity.yaml's 400,
 * 401, 403, 404 and 429), as the kind of message the screen shows. The API's `title` and `detail`
 * are developer-facing English and never shown (shared.yaml Problem): each kind has its own
 * translated message (adminMarketSetup `problem.<kind>`).
 */
export type ProblemKind =
  | "concurrentChange"
  | "stateConflict"
  | "openVersion"
  | "approvalRequired"
  | "marketState"
  | "packIncomplete"
  | "goLivePending"
  | "goLiveRequestState"
  | "goLiveStale"
  | "goLiveOwnerOnly"
  | "goLiveOwnRequest"
  | "requestInProgress"
  | "effectiveTimePassed"
  | "idempotencyKeyReused"
  | "invalidInput"
  | "badRequest"
  | "stepUpRequired"
  | "unauthorized"
  | "forbidden"
  | "notFound"
  | "conflict"
  | "unprocessable"
  | "tooManyRequests"
  | "unavailable";

export function problemKind(problem: ProblemInfo): ProblemKind {
  const type = problem.type?.startsWith(URN) === true ? problem.type.slice(URN.length) : null;
  switch (problem.status) {
    case 400:
      return "badRequest";
    case 401:
      return type === "step-up-required" ? "stepUpRequired" : "unauthorized";
    case 403:
      switch (type) {
        case "go-live-owner-only":
          return "goLiveOwnerOnly";
        case "go-live-own-request":
          return "goLiveOwnRequest";
        default:
          return "forbidden";
      }
    case 404:
      return "notFound";
    case 409:
      switch (type) {
        case "concurrent-change":
          return "concurrentChange";
        case "config-version-state-conflict":
          return "stateConflict";
        case "config-version-conflict":
          return "openVersion";
        case "config-approval-required":
          return "approvalRequired";
        case "market-state-conflict":
          return "marketState";
        case "market-pack-incomplete":
          return "packIncomplete";
        case "go-live-request-pending":
          return "goLivePending";
        case "go-live-request-state-conflict":
          return "goLiveRequestState";
        case "go-live-request-stale":
          return "goLiveStale";
        case "idempotency-request-in-progress":
          return "requestInProgress";
        default:
          return "conflict";
      }
    case 422:
      switch (type) {
        case "effective-time-passed":
          return "effectiveTimePassed";
        case "idempotency-key-reused":
          return "idempotencyKeyReused";
        default:
          return problem.errors.length > 0 ? "invalidInput" : "unprocessable";
      }
    case 429:
      return "tooManyRequests";
    default:
      return "unavailable";
  }
}

/**
 * Whether the same request may be sent again unchanged, so a retry keeps the action's
 * Idempotency-Key: the API could not be reached or failed (5xx, never kept by the API), was busy
 * (429), or is still handling the first attempt (409 idempotency-request-in-progress). Every other
 * answer is final for that key (the API replays it), so the next attempt is a new action.
 */
export function isRetryable(problem: ProblemInfo): boolean {
  const kind = problemKind(problem);
  return kind === "unavailable" || kind === "tooManyRequests" || kind === "requestInProgress";
}
