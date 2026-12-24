package com.homeservice.api.ledger;

/**
 * The side of a ledger entry. In every transaction the debits equal the credits.
 */
public enum EntrySide {

	DEBIT, CREDIT;

	/** The other side, used by reversing entries. */
	public EntrySide opposite() {
		return (this == DEBIT) ? CREDIT : DEBIT;
	}

}
