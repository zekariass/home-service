package com.homeservice.api.scheduling.agreement;

/**
 * The events of the agreement transition table, applied with
 * {@link AgreementService#transition}. The rows are listed in the table's documentation
 * ({@code AgreementLifecycle}).
 */
public enum AgreementEvent {

	/** The first payment is confirmed (billing): a one-time order or plan becomes active. */
	CONFIRM_PAYMENT,

	/** The first payment is confirmed for a placement: its trial starts. */
	START_TRIAL,

	/** A placement's trial ends and it becomes active. */
	END_TRIAL,

	/** The agreement pauses. */
	PAUSE,

	/** A paused agreement resumes. */
	RESUME,

	/** Notice is given on a placement. */
	GIVE_NOTICE,

	/** The agreement finishes as agreed. */
	COMPLETE,

	/** The agreement ends early; its open future occurrences are cancelled. */
	CANCEL

}
