package com.homeservice.api.billing;

/**
 * How the customer completes an attempt with a payment method (Design §10.1 step 4): market
 * configuration of each method, recorded on each attempt when it starts.
 */
public enum PaymentCustomerAction {

	/** The gateway's hosted page: the attempt has a checkout URL to send the customer to. */
	REDIRECT,

	/** A USSD or app prompt on the customer's phone, which they approve there. */
	APPROVE_ON_PHONE

}
