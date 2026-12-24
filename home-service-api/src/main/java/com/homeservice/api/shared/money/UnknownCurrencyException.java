package com.homeservice.api.shared.money;

/** A currency code that is not configured in the platform's currency table. */
public class UnknownCurrencyException extends IllegalArgumentException {

	public UnknownCurrencyException(String code) {
		super("Currency is not configured: " + code);
	}

}
