package com.homeservice.api.ledger;

/** The events that move a payout method; see {@link PayoutMethodTransitions#TABLE}. */
public enum PayoutMethodEvent {

	/** The provider added another method, which replaces this one. */
	REPLACE

}
