package com.homeservice.api.ledger;

/** Who holds an earning (ledger.yaml, HOLDS). */
public enum EarningHoldKind {

	/** Staff, during a dispute, with a reason; one at a time per earning. */
	STAFF,

	/** Another module's record, for example an open guarantee claim; it ends with that record. */
	RECORD

}
