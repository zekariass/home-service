package com.homeservice.api.scheduling.agreement;

/**
 * Where an agreement is in its own lifecycle (Design §8.5). Changed only through the agreement's
 * transition table; see {@link AgreementEvent}.
 */
public enum AgreementStatus {

	/** Created from an accepted offer; the first payment has not been confirmed. */
	AWAITING_PAYMENT,

	/** Running. */
	ACTIVE,

	/** A placement's trial period (Design §4.2). */
	TRIAL,

	/** Paused, for example while the customer travels (Design §4.1). */
	PAUSED,

	/** A placement working out its notice period (Design §4.2). */
	NOTICE_PERIOD,

	/** Finished as agreed. */
	COMPLETED,

	/** Ended early. */
	CANCELLED;

	/** Whether the agreement is over: completed or cancelled. */
	public boolean isTerminal() {
		return this == COMPLETED || this == CANCELLED;
	}

}
