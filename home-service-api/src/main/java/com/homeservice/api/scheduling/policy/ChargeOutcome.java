package com.homeservice.api.scheduling.policy;

/** What a charge rule decided for an action. */
public enum ChargeOutcome {

	/** The action is allowed and costs nothing. */
	FREE,

	/** The action is allowed and costs a fee (which a percentage rule can round to zero). */
	FEE,

	/** The policy does not allow the action at this time. */
	NOT_ALLOWED;

	/** Whether the action may go ahead. */
	public boolean allowed() {
		return this != NOT_ALLOWED;
	}

}
