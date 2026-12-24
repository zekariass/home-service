package com.homeservice.api.ledger.payrules;

/** How an assignment ended, for its pay. */
public enum PayOutcome {

	/** The work was done: pay for the worked period. */
	COMPLETED,

	/**
	 * The customer cancelled late or denied access, and the cancellation policy says the provider
	 * is compensated (Design §7.5; P0.22's {@code providerCompensated}): the late-cancellation
	 * share of the pay for the scheduled period.
	 */
	LATE_CANCELLED

}
