package com.homeservice.api.shared.money;

import java.util.Optional;

/**
 * Looks up the configured definition (code and exponent) of a currency. Inject this wherever an
 * amount has to be checked against, normalised to, or rounded to its currency's precision.
 * <p>
 * The markets module provides the implementation, reading its currency table. The interface lives
 * here so that the shared kernel never depends on a business module.
 */
public interface CurrencyDefinitions {

	/** The definition of the currency with this ISO 4217 code, if it is configured. */
	Optional<CurrencyDefinition> find(String code);

	/**
	 * The definition of the currency with this ISO 4217 code.
	 * @throws UnknownCurrencyException if the currency is not configured
	 */
	default CurrencyDefinition require(String code) {
		return find(code).orElseThrow(() -> new UnknownCurrencyException(code));
	}

}
