package com.homeservice.api.billing.payment.gateway;

/** A payment's state as the gateway reports it on a server-side verify call. */
public enum GatewayPaymentStatus {

	/** Collected. */
	SUCCEEDED,

	/** Failed, declined, cancelled or expired at the gateway. */
	FAILED,

	/** Not finished yet (the customer has not completed or approved it). */
	PENDING,

	/** The gateway has no such payment (yet). */
	NOT_FOUND

}
