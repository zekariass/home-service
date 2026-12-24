package com.homeservice.api.markets;

/**
 * Why an address does not fit the market's address schema.
 *
 * @param fieldKey the field concerned
 * @param problem what is wrong with it
 */
public record AddressViolation(String fieldKey, Problem problem) {

	public enum Problem {

		/** A required field is missing or blank. */
		MISSING,

		/** The schema has no such field, for example a postcode in Ethiopia. */
		UNKNOWN_FIELD,

		/** A text value is longer than the field allows. */
		TOO_LONG,

		/** A value has the wrong form: not {@code "latitude,longitude"}, or not an ID. */
		INVALID_VALUE

	}

}
