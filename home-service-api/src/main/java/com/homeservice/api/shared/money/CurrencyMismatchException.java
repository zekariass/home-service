package com.homeservice.api.shared.money;

/**
 * An operation combined amounts, or an amount and a currency definition, in different
 * currencies. Money is never converted implicitly.
 */
public class CurrencyMismatchException extends IllegalArgumentException {

	public CurrencyMismatchException(String expected, String actual) {
		super("Currency mismatch: expected " + expected + " but got " + actual);
	}

}
