package com.homeservice.api.booking;

import java.util.Objects;

/**
 * One problem of a well-formed but unacceptable input (contract InputError): where it is, as a JSON
 * pointer into the request body, and a stable code for the client's own translated message. Never
 * a submitted value: a pointer names fields and question IDs only.
 *
 * @param pointer for example {@code /form/answers/bedrooms}
 * @param code for example {@code required}, {@code outside_coverage}
 */
public record InputError(String pointer, String code) {

	public InputError {
		Objects.requireNonNull(pointer, "pointer");
		Objects.requireNonNull(code, "code");
	}

}
