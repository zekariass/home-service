package com.homeservice.api.provider;

/** Why a provider is not eligible for a service (provider.yaml ProviderEligibilityReasonCode). */
public enum EligibilityReasonCode {

	/** The status is not ACTIVE. */
	PROVIDER_NOT_ACTIVE,

	/** Not activated for the service's category. */
	CATEGORY_NOT_ACTIVATED,

	/** No skill of the service's category (Q8). */
	SKILL_MISSING,

	/** A stage the service's risk tier requires is not satisfied. */
	CHECK_NOT_SATISFIED

}
