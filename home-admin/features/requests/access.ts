import type { AdminOffer, AdminOfferVersion, AdminRequest, RequestStatus } from "./api";

/**
 * The permission codes the booking contract names for the staff request and offer operations
 * (booking.yaml header). OPEN-QUESTION (P1.A0-C, Q1, contracts/openapi/modules/booking.yaml):
 * the codes are proposed by the contract and which roles hold them is open; the console invents
 * none. A permission to change never implies the one to read, so each action checks all it needs.
 */
export const PERMISSIONS = {
  viewRequests: "booking.view-requests",
  manageRequests: "booking.manage-requests",
  manageOffers: "booking.manage-offers",
  viewSafeguardingDetails: "booking.view-safeguarding-details",
} as const;

function holds(permissions: readonly string[], code: string): boolean {
  return permissions.includes(code);
}

/** What the screens offer, from the per-operation permissions (manage never implies view). */
export function requestAbilities(permissions: readonly string[]) {
  const view = holds(permissions, PERMISSIONS.viewRequests);
  return {
    viewRequests: view,
    manageRequests: view && holds(permissions, PERMISSIONS.manageRequests),
    manageOffers: view && holds(permissions, PERMISSIONS.manageOffers),
    /**
     * Only shapes the page (which notice it shows). The API decides what a response holds: answers
     * to safeguarding questions are left out unless the caller holds the permission.
     */
    viewSafeguardingDetails: view && holds(permissions, PERMISSIONS.viewSafeguardingDetails),
  };
}

export type RequestAbilities = ReturnType<typeof requestAbilities>;

/** Request statuses in which the review actions apply (booking.yaml, the request transitions). */
const START_REVIEW: readonly RequestStatus[] = ["SUBMITTED", "CLARIFICATION_REQUIRED"];
const DECLINE: readonly RequestStatus[] = ["SUBMITTED", "UNDER_REVIEW", "CLARIFICATION_REQUIRED"];
/** `updateOfferDraft` and `reviseOffer` (booking.yaml "Request states for the offer operations"). */
const DRAFTING: readonly RequestStatus[] = ["UNDER_REVIEW", "OFFERED", "EXPIRED", "CLARIFICATION_REQUIRED"];
/** `sendOffer`: not while the request awaits clarification. */
const SENDING: readonly RequestStatus[] = ["UNDER_REVIEW", "OFFERED", "EXPIRED"];

/** The offer's open draft version, if it has one. */
export function draftOf(offer: AdminOffer | null): AdminOfferVersion | null {
  if (offer === null || offer.draftVersion === undefined) return null;
  return offer.versions.find((version) => version.version === offer.draftVersion && version.status === "DRAFT") ?? null;
}

/** The offer's SENT version (the one the customer can accept while it has not expired), if any. */
export function sentOf(offer: AdminOffer | null): AdminOfferVersion | null {
  return offer?.versions.find((version) => version.status === "SENT") ?? null;
}

/** Whether a version was ever sent to the customer (a WITHDRAWN version with no `sentAt` is a discarded draft). */
export function wasSent(version: AdminOfferVersion): boolean {
  return version.sentAt !== undefined;
}

/**
 * The actions the request's and offer's states allow, before the permission check. These only
 * shape the page: the API checks the state again and answers 409 `booking-state-conflict` when it
 * does not allow the action (for example after the customer acted in the meantime).
 */
export function requestActions(request: Pick<AdminRequest, "status">, offer: AdminOffer | null) {
  const draft = draftOf(offer);
  const sent = sentOf(offer);
  const status = request.status;
  return {
    startReview: START_REVIEW.includes(status),
    requestClarification: status === "UNDER_REVIEW",
    decline: DECLINE.includes(status),
    createOffer: status === "UNDER_REVIEW" && offer === null,
    updateDraft: draft !== null && DRAFTING.includes(status),
    sendDraft: draft !== null && SENDING.includes(status),
    /** A draft exists, but the request awaits clarification: it can be prepared, not sent. */
    sendBlockedByClarification: draft !== null && status === "CLARIFICATION_REQUIRED",
    discardDraft: draft !== null,
    revise: offer !== null && draft === null && DRAFTING.includes(status) && offer.versions.some(wasSent),
    withdrawSent: sent !== null,
  };
}

export type RequestActions = ReturnType<typeof requestActions>;
