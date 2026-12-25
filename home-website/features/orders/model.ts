import type { TimelineState } from "@/components/ui/details";
import type { IconName } from "@/components/ui/icons";
import type { ChipTone } from "@/components/ui/ui";
import type { CustomerCheckInCode, CustomerVisit, OccurrenceStatus } from "@/lib/api/fulfilment";
import type { ApiResult } from "@/lib/api/http";
import type { AgreementStatus } from "@/lib/api/scheduling";

/*
 * What the order and visit pages show and allow, from the contracts (scheduling.yaml,
 * fulfilment.yaml). Pure functions of the API's records; the backend decides and answers 409 when
 * the state changed meanwhile.
 */

export const AGREEMENT_STATUS_CHIP: Record<AgreementStatus, { readonly tone: ChipTone; readonly icon: IconName }> = {
  AWAITING_PAYMENT: { tone: "warning", icon: "clock" },
  ACTIVE: { tone: "success", icon: "check" },
  TRIAL: { tone: "info", icon: "clock" },
  PAUSED: { tone: "neutral", icon: "clock" },
  NOTICE_PERIOD: { tone: "warning", icon: "info" },
  COMPLETED: { tone: "success", icon: "check" },
  CANCELLED: { tone: "neutral", icon: "close-small" },
};

/** Figma "Status chip" in the visits table (40:1034): Scheduled, Finding provider, and so on. */
export const OCCURRENCE_STATUS_CHIP: Record<OccurrenceStatus, { readonly tone: ChipTone; readonly icon: IconName }> = {
  SCHEDULED: { tone: "warning", icon: "clock" },
  PROVIDER_CONFIRMED: { tone: "brand", icon: "calendar-small" },
  EN_ROUTE: { tone: "info", icon: "clock" },
  ARRIVED: { tone: "info", icon: "check" },
  IN_PROGRESS: { tone: "info", icon: "clock" },
  COMPLETED: { tone: "success", icon: "check" },
  MISSED: { tone: "danger", icon: "alert-circle" },
  NO_ACCESS: { tone: "danger", icon: "alert-circle" },
  SKIPPED: { tone: "neutral", icon: "refresh-small" },
  RESCHEDULED: { tone: "neutral", icon: "refresh-small" },
  CANCELLED: { tone: "neutral", icon: "close-small" },
};

/** fulfilment.yaml getMyCheckInCode: the code exists only while the provider is confirmed or on the way. */
export function hasCheckInCode(status: OccurrenceStatus): boolean {
  return status === "PROVIDER_CONFIRMED" || status === "EN_ROUTE";
}

/** fulfilment.yaml getMyVisitCompletion: the completion record of a COMPLETED visit. */
export function hasCompletion(status: OccurrenceStatus): boolean {
  return status === "COMPLETED";
}

/** fulfilment.yaml confirmMyVisitCompletion: a COMPLETED visit the customer has not confirmed yet. */
export function canConfirmCompletion(visit: Pick<CustomerVisit, "occurrenceStatus" | "completionConfirmedAt">): boolean {
  return visit.occurrenceStatus === "COMPLETED" && visit.completionConfirmedAt === undefined;
}

/** The statuses of a visit that did not or will not happen as planned (visitSteps is null for them). */
export type EndedStatus = "MISSED" | "NO_ACCESS" | "SKIPPED" | "RESCHEDULED" | "CANCELLED";

export type VisitStepKey = "confirmed" | "onTheWay" | "arrived" | "started" | "completed";

const STEP_ORDER: readonly VisitStepKey[] = ["confirmed", "onTheWay", "arrived", "started", "completed"];

/** The step each status has reached; null for a visit that will not happen as planned. */
const REACHED: Partial<Record<OccurrenceStatus, number>> = {
  SCHEDULED: -1,
  PROVIDER_CONFIRMED: 0,
  EN_ROUTE: 1,
  ARRIVED: 2,
  IN_PROGRESS: 3,
  COMPLETED: 4,
};

/**
 * Figma "Visit day" (29:2614) timeline: confirmed, on the way, arrived (checked in), started,
 * completed. Steps up to the current status are done, the next one is current; null for a missed,
 * skipped, rescheduled or cancelled visit, which shows its status instead.
 */
export function visitSteps(status: OccurrenceStatus): readonly { readonly key: VisitStepKey; readonly state: TimelineState }[] | null {
  const reached = REACHED[status];
  if (reached === undefined) return null;
  return STEP_ORDER.map((key, index) => ({
    key,
    state: index <= reached ? "done" : index === reached + 1 ? "current" : "upcoming",
  }));
}

/** Splits a four-digit code into its digits, for display one per box; anything else as it came. */
export function codeDigits(code: string): readonly string[] {
  return /^[0-9]{4}$/.test(code) ? code.split("") : [code];
}

/** The check-in code as the visit page shows it: the code, or why there is none. */
export type CheckInCodeState =
  | { readonly kind: "code"; readonly code: CustomerCheckInCode }
  /** 403: a payer who is not the recipient (a gift, Design §6.9) never sees the recipient's code. */
  | { readonly kind: "recipient-only" }
  /** Could not be read (or no longer exists: 409 after the provider checked in). */
  | { readonly kind: "unavailable" }
  /** The visit's status has no code, so it was not asked for. */
  | { readonly kind: "none" };

/** What getMyCheckInCode answered (null when it was not called), as the page shows it. */
export function checkInCodeState(result: ApiResult<CustomerCheckInCode> | null): CheckInCodeState {
  if (result === null) return { kind: "none" };
  if (result.ok) return { kind: "code", code: result.data };
  return result.problem.status === 403 ? { kind: "recipient-only" } : { kind: "unavailable" };
}
