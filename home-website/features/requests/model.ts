import type { ChipTone } from "@/components/ui/ui";
import type { IconName } from "@/components/ui/icons";
import type { TimelineState } from "@/components/ui/details";
import type { CustomerOffer, CustomerOfferVersion, CustomerRequest, OfferStatus, RequestStatus } from "@/lib/api/booking";

/*
 * What the request and offer pages show and allow, from the contract (booking.yaml): pure
 * functions of the API's records, so they are tested without a server. The rules themselves are
 * the backend's; these only decide which buttons to offer, and the backend answers 409 when the
 * state changed meanwhile.
 */

/** Figma "Status chip" tones: Neutral draft, Info processing, Warning awaiting, Success done, Danger ended. */
export const REQUEST_STATUS_CHIP: Record<RequestStatus, { readonly tone: ChipTone; readonly icon: IconName }> = {
  DRAFT: { tone: "neutral", icon: "file-text" },
  SUBMITTED: { tone: "info", icon: "clock" },
  UNDER_REVIEW: { tone: "info", icon: "clock" },
  CLARIFICATION_REQUIRED: { tone: "warning", icon: "info" },
  SHORTLISTING: { tone: "info", icon: "clock" },
  MEET_AND_GREET: { tone: "info", icon: "clock" },
  OFFERED: { tone: "warning", icon: "clock" },
  ACCEPTED: { tone: "success", icon: "check" },
  WITHDRAWN: { tone: "neutral", icon: "close-small" },
  DECLINED: { tone: "danger", icon: "alert-circle" },
  EXPIRED: { tone: "danger", icon: "alert-circle" },
};

export const OFFER_STATUS_CHIP: Record<OfferStatus, { readonly tone: ChipTone; readonly icon: IconName }> = {
  DRAFT: { tone: "neutral", icon: "file-text" },
  SENT: { tone: "warning", icon: "clock" },
  ACCEPTED: { tone: "success", icon: "check" },
  REJECTED: { tone: "neutral", icon: "close-small" },
  EXPIRED: { tone: "danger", icon: "alert-circle" },
  WITHDRAWN: { tone: "neutral", icon: "close-small" },
  SUPERSEDED: { tone: "neutral", icon: "refresh-small" },
};

/** booking.yaml withdrawMyRequest: "from DRAFT, SUBMITTED, UNDER_REVIEW, CLARIFICATION_REQUIRED, OFFERED or EXPIRED". */
const WITHDRAWABLE: ReadonlySet<RequestStatus> = new Set(["DRAFT", "SUBMITTED", "UNDER_REVIEW", "CLARIFICATION_REQUIRED", "OFFERED", "EXPIRED"]);

export function canWithdraw(status: RequestStatus): boolean {
  return WITHDRAWABLE.has(status);
}

/** booking.yaml respondToClarification: CLARIFICATION_REQUIRED to UNDER_REVIEW. */
export function canRespond(request: Pick<CustomerRequest, "status" | "clarification">): boolean {
  return request.status === "CLARIFICATION_REQUIRED" && request.clarification !== undefined;
}

/** booking.yaml getMyRequest: `offerExpectedBy` is the quote SLA while SUBMITTED or UNDER_REVIEW. */
export function showsOfferDue(request: Pick<CustomerRequest, "status" | "offerExpectedBy">): request is { status: RequestStatus; offerExpectedBy: string } {
  return (request.status === "SUBMITTED" || request.status === "UNDER_REVIEW") && request.offerExpectedBy !== undefined;
}

export type RequestStepKey = "submitted" | "review" | "offer" | "accept";

/**
 * The four steps of Figma 38:767 (submitted, under review, offer sent, you accept and pay) for a
 * request that is still under way; null for one that ended (withdrawn, declined) or is a draft.
 */
export function requestSteps(status: RequestStatus): Record<RequestStepKey, TimelineState> | null {
  switch (status) {
    case "SUBMITTED":
    case "UNDER_REVIEW":
    case "CLARIFICATION_REQUIRED":
    case "SHORTLISTING":
    case "MEET_AND_GREET":
      return { submitted: "done", review: "current", offer: "upcoming", accept: "upcoming" };
    case "OFFERED":
    case "EXPIRED":
      return { submitted: "done", review: "done", offer: "done", accept: "current" };
    case "ACCEPTED":
      return { submitted: "done", review: "done", offer: "done", accept: "done" };
    case "DRAFT":
    case "WITHDRAWN":
    case "DECLINED":
      return null;
  }
}

/**
 * The version the customer can accept or reject now: the offer's `acceptableVersion`, if it is
 * SENT and its `expiresAt` has not passed at `now` (the backend checks again and answers 409).
 */
export function acceptableVersionOf(offer: CustomerOffer, now: number): CustomerOfferVersion | null {
  if (offer.acceptableVersion === undefined) return null;
  const version = offer.versions.find((candidate) => candidate.version === offer.acceptableVersion);
  if (version === undefined || version.status !== "SENT") return null;
  return Date.parse(version.expiresAt) > now ? version : null;
}

/** The version the page shows first: the acceptable one, else the newest. */
export function shownVersionOf(offer: CustomerOffer, now: number): CustomerOfferVersion {
  return acceptableVersionOf(offer, now) ?? [...offer.versions].sort((a, b) => b.version - a.version)[0]!;
}
