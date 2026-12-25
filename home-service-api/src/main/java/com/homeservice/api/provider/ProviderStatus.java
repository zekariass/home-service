package com.homeservice.api.provider;

/**
 * Where a provider record is in its own lifecycle (provider.yaml ProviderStatus, Q2).
 * {@link #APPLICATION_CLOSED} and {@link #OFFBOARDED} are final: a person who applies again or is
 * re-hired gets a new record.
 */
public enum ProviderStatus {

	/** In the recruitment pipeline. */
	APPLICANT,

	/** Activated; eligible only for the categories currently active, so possibly for none. */
	ACTIVE,

	/** Temporarily not eligible for any work, with a recorded reason. */
	SUSPENDED,

	/** Left or was removed, with a recorded reason. Final. */
	OFFBOARDED,

	/** An applicant who did not proceed, with a recorded reason. Final. */
	APPLICATION_CLOSED;

	/** Whether the record is open: not closed or offboarded (provider.yaml Q2). */
	public boolean isOpen() {
		return this != OFFBOARDED && this != APPLICATION_CLOSED;
	}

	/** Whether stage outcomes and skills may be recorded: APPLICANT, ACTIVE or SUSPENDED. */
	public boolean isInPipelineOrActive() {
		return this == APPLICANT || this == ACTIVE || this == SUSPENDED;
	}

}
