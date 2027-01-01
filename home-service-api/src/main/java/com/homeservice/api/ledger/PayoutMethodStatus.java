package com.homeservice.api.ledger;

/** The states of a provider's payout method (ledger.yaml, PAYOUT METHOD STATES). */
public enum PayoutMethodStatus {

	/** Where the provider's payouts go, from {@code usableFrom} on; at most one per provider in a market. */
	ACTIVE,

	/** Replaced by a newer method; kept as the record of where earlier payouts went. Final. */
	REPLACED

}
