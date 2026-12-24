import type { PriceBookVersion, PriceBookVersionSummary } from "./api";

/**
 * The permission codes the contract names for these operations (catalogue.yaml and pricing.yaml
 * headers, P0.29b). OPEN-QUESTION (P0.29b, Q1, https://github.com/zekariass/home-service/pull/54):
 * the codes are proposed by the contract and which roles hold them is open; the console invents
 * none. A permission to change never implies the one to read, so each action checks all it needs.
 */
export const PERMISSIONS = {
  viewServices: "catalogue.view-services",
  manageForms: "catalogue.manage-forms",
  publishForms: "catalogue.publish-forms",
  viewPriceBooks: "pricing.view-price-books",
  managePriceBooks: "pricing.manage-price-books",
  approvePriceBooks: "pricing.approve-price-books",
} as const;

/** Whether the staff member holds every one of the permissions in the selected market. */
export function holdsAll(permissions: readonly string[], ...required: readonly string[]): boolean {
  return required.every((code) => permissions.includes(code));
}

/** What the screen offers for one area, from the per-operation permissions (manage never implies view). */
export function catalogueAbilities(permissions: readonly string[]) {
  const view = holdsAll(permissions, PERMISSIONS.viewServices);
  const viewPrices = holdsAll(permissions, PERMISSIONS.viewPriceBooks);
  return {
    viewServices: view,
    manageForms: view && holdsAll(permissions, PERMISSIONS.manageForms),
    publishForms: view && holdsAll(permissions, PERMISSIONS.publishForms),
    viewPriceBooks: viewPrices,
    managePriceBooks: viewPrices && holdsAll(permissions, PERMISSIONS.managePriceBooks),
    approvePriceBooks: viewPrices && holdsAll(permissions, PERMISSIONS.approvePriceBooks),
  };
}

export type CatalogueAbilities = ReturnType<typeof catalogueAbilities>;

/** Who is looking, as far as the maker-checker check of the console can tell. */
export interface Viewer {
  readonly permissions: readonly string[];
  /**
   * The staff member's user ID, compared with the approval's `makerId` (the submitter). Null with
   * the development sign-in placeholder, which has no identity (D5); P0.12's staff session gives it.
   */
  readonly staffId: string | null;
  /**
   * The price book versions this staff member created, edited or submitted through this console
   * (lib: made-versions cookie). The contract names only the submitter (`approval.makerId`), not
   * the creator or the editors, so the console also remembers its own makers' actions.
   */
  readonly madeVersionIds: readonly string[];
}

export type DecisionBlock = "notPending" | "noPermission" | "maker" | null;

/**
 * Why the staff member may not approve or reject this version, or null if the console offers the
 * decision. A checker holds `pricing.approve-price-books` (and view) and is not a maker of the
 * version: not its creator, an editor or anyone who submitted it (pricing.yaml, P0.23's
 * `approver-is-not-maker`). The console can only see part of that: the submitter (approval
 * makerId), and the versions this staff member made here. The API decides: a 403 for a maker the
 * console could not see is still shown as such (problem `forbidden`).
 */
export function decisionBlock(version: Pick<PriceBookVersion, "status" | "versionId" | "approval">, viewer: Viewer): DecisionBlock {
  if (version.status !== "PENDING_APPROVAL") return "notPending";
  if (!catalogueAbilities(viewer.permissions).approvePriceBooks) return "noPermission";
  if (viewer.madeVersionIds.includes(version.versionId)) return "maker";
  if (viewer.staffId !== null && version.approval?.makerId === viewer.staffId) return "maker";
  return null;
}

/** The actions a version's status allows (pricing.yaml), before the permission check. */
export function priceBookActions(version: Pick<PriceBookVersionSummary, "status" | "inEffect" | "effectiveFrom">, now: Date) {
  const scheduled =
    version.status === "PUBLISHED" && !version.inEffect && version.effectiveFrom !== undefined && Date.parse(version.effectiveFrom) > now.getTime();
  return {
    edit: version.status === "DRAFT",
    submit: version.status === "DRAFT",
    discard: version.status === "DRAFT",
    withdraw: version.status === "PENDING_APPROVAL",
    review: version.status === "PENDING_APPROVAL",
    cancel: scheduled,
  };
}
