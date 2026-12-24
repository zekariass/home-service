package com.homeservice.api.billing;

/**
 * The events of the payment attempt transition table. The rows are listed in the table's
 * documentation ({@code PaymentAttemptLifecycle}).
 */
public enum PaymentAttemptEvent {

	/** The gateway accepted the payment request. */
	DISPATCH,

	/** The gateway refused the payment request outright. */
	REFUSE_DISPATCH,

	/** The gateway confirmed the payment server-side, and the intent was not paid yet. */
	CONFIRM_SUCCESS,

	/** The gateway confirmed the payment server-side, but the intent was already paid by another attempt. */
	CONFIRM_DUPLICATE_SUCCESS,

	/** The gateway confirmed server-side that the payment failed. */
	CONFIRM_FAILURE

}
