import type { ProblemInfo } from "./api";

const URN = "urn:home-service:problem:";

/**
 * Every problem the screens' operations can answer with (booking.yaml BookingConflict,
 * OfferConflict, InvalidInput and BookingUnavailable, shared.yaml and identity.yaml's 400, 401,
 * 403, 404 and 429), as the kind of message the screen shows. The API's `title` and `detail` are
 * developer-facing English and never shown (shared.yaml Problem): each kind has its own translated
 * message (adminRequests `problem.<kind>`).
 *
 * `sendStateConflict` is a 409 `booking-state-conflict` on `sendOffer`. The contract gives it one
 * problem type for every refusal, including "the policy versions in force are no longer those the
 * draft was priced with": the message says to save the draft again (which takes the new policies)
 * and then send it, or to reload to see what changed.
 */
export type ProblemKind =
  | "concurrentChange"
  | "stateConflict"
  | "sendStateConflict"
  | "providerHoldConflict"
  | "invalidInput"
  | "unprocessable"
  | "badRequest"
  | "unauthorized"
  | "forbidden"
  | "notFound"
  | "conflict"
  | "tooManyRequests"
  | "notReady"
  | "unavailable";

/** The operation a problem answered, where its meaning depends on it. */
export type ProblemContext = "send" | "other";

export function problemKind(problem: ProblemInfo, context: ProblemContext = "other"): ProblemKind {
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
      switch (type) {
        case "concurrent-change":
          return "concurrentChange";
        case "booking-state-conflict":
          return context === "send" ? "sendStateConflict" : "stateConflict";
        case "provider-hold-conflict":
          return "providerHoldConflict";
        default:
          return "conflict";
      }
    case 422:
      return problem.errors.length > 0 ? "invalidInput" : "unprocessable";
    case 429:
      return "tooManyRequests";
    case 503:
      return type === "booking-unavailable" ? "notReady" : "unavailable";
    default:
      return "unavailable";
  }
}

/**
 * Whether the page should be rendered again after this answer: the record changed under the
 * staff member (409 concurrent-change) or is in another state than the page showed (409
 * booking-state-conflict), so the page shows its latest state and the next attempt carries the
 * new lockVersion.
 */
export function refreshesPage(kind: ProblemKind | string): boolean {
  return kind === "concurrentChange" || kind === "stateConflict" || kind === "sendStateConflict";
}
