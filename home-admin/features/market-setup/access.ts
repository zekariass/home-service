import type { GoLiveRequest, MarketPack, SettingsVersionSummary } from "./api";

/**
 * The permission codes markets.yaml proposes for market set-up (AUDIENCES AND PATHS).
 * OPEN-QUESTION (P1.Y0-C, Q1, https://github.com/zekariass/home-service/pull/109): which roles hold
 * them, and how `markets.create-markets` is held without a market, are open; the console invents
 * none. A permission to change never implies the one to read, so each action checks all it needs.
 * There is deliberately NO permission to approve go-live: only the owner account decides (D16),
 * and the console learns that only from the API (`callerCanDecide`).
 */
export const PERMISSIONS = {
  createMarkets: "markets.create-markets",
  viewSetup: "markets.view-setup",
  manageSetup: "markets.manage-setup",
  publishSettings: "markets.publish-settings",
  approveSettings: "markets.approve-settings",
  recordEvidence: "markets.record-pack-evidence",
  requestGoLive: "markets.request-go-live",
} as const;

/** Whether the staff member holds every one of the permissions. */
export function holdsAll(permissions: readonly string[], ...required: readonly string[]): boolean {
  return required.every((code) => permissions.includes(code));
}

/** What the screens offer, from the per-operation permissions (manage never implies view). */
export function marketSetupAbilities(permissions: readonly string[]) {
  const view = holdsAll(permissions, PERMISSIONS.viewSetup);
  return {
    createMarkets: holdsAll(permissions, PERMISSIONS.createMarkets),
    viewSetup: view,
    manageSetup: view && holdsAll(permissions, PERMISSIONS.manageSetup),
    publishSettings: view && holdsAll(permissions, PERMISSIONS.publishSettings),
    approveSettings: view && holdsAll(permissions, PERMISSIONS.approveSettings),
    recordEvidence: view && holdsAll(permissions, PERMISSIONS.recordEvidence),
    requestGoLive: view && holdsAll(permissions, PERMISSIONS.requestGoLive),
  };
}

export type MarketSetupAbilities = ReturnType<typeof marketSetupAbilities>;

/** Who is looking, as far as the console can tell. */
export interface Viewer {
  readonly permissions: readonly string[];
  /**
   * The staff member's user ID, compared with a record's `createdBy`, `submittedBy` or
   * `requestedBy`. Null with the development sign-in placeholder, which has no identity (D5);
   * P0.12's staff session gives it.
   */
  readonly staffId: string | null;
  /**
   * The settings versions this staff member created, edited or submitted through this console
   * (made-versions cookie). The contract names the creator and the submitter, but not the editors,
   * so the console also remembers its own makers' actions.
   */
  readonly madeVersionIds: readonly string[];
}

export type SettingsDecisionBlock = "notPending" | "noPermission" | "maker" | null;

/**
 * Why the staff member may not approve or reject this settings version, or null if the console
 * offers the decision. A checker holds `markets.approve-settings` (and view) and is not a maker of
 * the version: its creator, an editor or its submitter (markets.yaml decideAdminMarketSettingsVersion).
 * The API decides: a 403 for a maker the console could not see is still shown as such.
 */
export function settingsDecisionBlock(version: Pick<SettingsVersionSummary, "status" | "versionId" | "createdBy" | "submittedBy">, viewer: Viewer): SettingsDecisionBlock {
  if (version.status !== "PENDING_APPROVAL") return "notPending";
  if (!marketSetupAbilities(viewer.permissions).approveSettings) return "noPermission";
  if (viewer.madeVersionIds.includes(version.versionId)) return "maker";
  if (viewer.staffId !== null && (version.createdBy === viewer.staffId || version.submittedBy === viewer.staffId)) return "maker";
  return null;
}

/** The actions a settings version's status allows (markets.yaml SETTINGS SECTIONS), before the permission check. */
export function settingsVersionActions(version: Pick<SettingsVersionSummary, "status" | "inEffect" | "effectiveFrom">, approvalRequired: boolean, now: Date) {
  const draft = version.status === "DRAFT";
  const scheduled =
    version.status === "PUBLISHED" && !version.inEffect && version.effectiveFrom !== undefined && Date.parse(version.effectiveFrom) > now.getTime();
  return {
    edit: draft,
    publish: draft && !approvalRequired,
    submit: draft && approvalRequired,
    discard: draft,
    decide: version.status === "PENDING_APPROVAL",
    cancel: scheduled,
  };
}

/**
 * Whether the console shows the owner's approve and reject actions on a go-live request (D16).
 * Only when the API says this caller may decide it (`callerCanDecide`: true only for the owner
 * account on a PENDING request it did not make), and never to the requester, should the console
 * know who that is. No permission or role turns it on: the decision is not a permission.
 */
export function showsGoLiveDecision(request: Pick<GoLiveRequest, "status" | "callerCanDecide" | "requestedBy">, viewer: Pick<Viewer, "staffId">): boolean {
  if (request.status !== "PENDING" || request.callerCanDecide !== true) return false;
  return viewer.staffId === null || request.requestedBy !== viewer.staffId;
}

export type ApprovalBlock = "packIncomplete" | "stale" | null;

/**
 * Why the owner's approval cannot succeed now, from what the review page shows: the Market Pack
 * the owner is looking at is not complete, or its fingerprint is not the one the request recorded
 * (the set-up changed since the request: markets.yaml GO-LIVE, "the owner approves what they
 * reviewed, and what was requested"). The API decides again (409 market-pack-incomplete or
 * go-live-request-stale); rejecting stays possible either way.
 */
export function approvalBlock(request: Pick<GoLiveRequest, "packFingerprint">, pack: Pick<MarketPack, "complete" | "fingerprint">): ApprovalBlock {
  if (!pack.complete) return "packIncomplete";
  if (pack.fingerprint !== request.packFingerprint) return "stale";
  return null;
}

/** The Market Pack items that are not done: an automatic check FAILED, an evidence item MISSING. */
export function unmetItems(pack: Pick<MarketPack, "items">): MarketPack["items"] {
  return pack.items.filter((item) => item.status === "FAILED" || item.status === "MISSING");
}

export type GoLiveRequestBlock = "live" | "pending" | "incomplete" | "noPermission" | null;

/** Why the go-live request button is disabled, or null if it may be pressed (markets.yaml GO-LIVE guards). */
export function goLiveRequestBlock(
  market: { readonly status: string; readonly pendingGoLiveRequestId?: string },
  pack: Pick<MarketPack, "complete" | "items">,
  abilities: Pick<MarketSetupAbilities, "requestGoLive">,
): GoLiveRequestBlock {
  if (market.status !== "DRAFT") return "live";
  if (market.pendingGoLiveRequestId !== undefined) return "pending";
  if (!pack.complete || unmetItems(pack).length > 0) return "incomplete";
  if (!abilities.requestGoLive) return "noPermission";
  return null;
}
