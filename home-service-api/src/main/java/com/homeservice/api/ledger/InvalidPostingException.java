package com.homeservice.api.ledger;

/**
 * A posting that would break the ledger's rules: it does not balance, has fewer than two lines,
 * mixes currencies, or has an amount that is not positive. Nothing is written.
 */
public class InvalidPostingException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	public InvalidPostingException(String message) {
		super(message);
	}

}
