package com.homeservice.api.scheduling.agreement;

/** The events of the change-request transition table. */
enum ChangeRequestEvent {

	/** Operations (or the system) approve a request they decide. */
	APPROVE,

	/** Operations (or the system) decline a request they decide. */
	DECLINE,

	/** The customer approves a request they decide (an extension, Design §6.6). */
	CUSTOMER_APPROVE,

	/** The customer declines a request they decide. */
	CUSTOMER_DECLINE,

	/** Nobody decided in time. */
	EXPIRE,

	/** The approved change is made to the agreement or occurrence. */
	APPLY

}
