package com.homeservice.api.billing;

/**
 * Why an attempt failed, for the customer's translated message: each gateway adapter maps its own
 * failure codes to one of these ({@code PaymentGateway#failureReason}).
 */
public enum PaymentFailureReason {

	/** Refused by the bank, card or wallet. */
	DECLINED,

	INSUFFICIENT_FUNDS,

	/** The gateway could not process it. */
	GATEWAY_ERROR,

	OTHER

}
