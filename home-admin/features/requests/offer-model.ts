import type { AdminOfferVersion, AdminRequest, AgreementKind, PriceCondition, ProviderArrangementKind, Schedule, ServiceModel } from "./api";

/*
 * What the offer builder's fields start with: the open draft's choices when there is one, else
 * the request's own (its variant, the agreement kind of its model and its preferred schedule).
 * Nothing is invented: a choice the request does not make is left empty for the operator.
 */

/** booking.yaml AgreementKind: "It corresponds to the request's model". */
export const KIND_OF_MODEL: Record<ServiceModel, AgreementKind> = {
  ONE_TIME_VISIT: "ONE_TIME_ORDER",
  RECURRING_PLAN: "RECURRING_PLAN",
  PLACEMENT: "PLACEMENT",
};

export interface DraftDefaults {
  readonly variantCode: string;
  readonly agreementKind: AgreementKind | "";
  readonly schedule: Schedule | null;
  readonly conditions: readonly PriceCondition[];
  readonly providerKind: ProviderArrangementKind | "";
  readonly providerId: string;
  readonly messageToCustomer: string;
}

export function draftDefaults(request: Pick<AdminRequest, "variantCode" | "model" | "preferredSchedule">, draft: AdminOfferVersion | null): DraftDefaults {
  if (draft !== null) {
    return {
      variantCode: draft.variantCode,
      agreementKind: draft.agreementKind,
      schedule: draft.schedule,
      conditions: draft.price.conditions,
      providerKind: draft.providerArrangement.kind,
      providerId: draft.providerArrangement.providerId ?? "",
      messageToCustomer: draft.messageToCustomer ?? "",
    };
  }
  return {
    variantCode: request.variantCode ?? "",
    agreementKind: request.model === undefined ? "" : KIND_OF_MODEL[request.model],
    schedule: request.preferredSchedule ?? null,
    conditions: [],
    // OPEN-QUESTION (P1.A0-C, Q17; P1.A1 Q-A1-4, https://github.com/zekariass/home-service/issues/72):
    // provider holds do not exist yet, so the backend answers PROVISIONALLY_ALLOCATED with 422
    // `arrangement_not_supported`. The operator still chooses; nothing is preselected.
    providerKind: "",
    providerId: "",
    messageToCustomer: "",
  };
}
