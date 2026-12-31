package com.homeservice.api.fulfilment;

/** Why the provider checks in by GPS rather than with the customer's code (fulfilment.yaml GpsFallbackReason). */
public enum GpsFallbackReason {

	CUSTOMER_CANNOT_SHOW_CODE, CUSTOMER_NOT_PRESENT, CODE_LOCKED, NO_NETWORK, OTHER

}
