package com.homeservice.api.administration;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Checks the identifiers callers pass to the status history and audit log, so timelines and
 * audit searches stay consistent across modules.
 */
final class Names {

	/** Lower case, words joined by dots, hyphens or underscores: {@code booking.request}. */
	private static final Pattern DOTTED = Pattern.compile("[a-z][a-z0-9]*([._-][a-z0-9]+)*");

	/** Lower-case kebab case: {@code admin-console}. */
	private static final Pattern KEBAB = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	private Names() {
	}

	static String dotted(String value, String what, String example) {
		return check(value, DOTTED, what, example);
	}

	static String kebab(String value, String what, String example) {
		return check(value, KEBAB, what, example);
	}

	static String notBlank(String value, String what) {
		Objects.requireNonNull(value, what);
		if (value.isBlank()) {
			throw new IllegalArgumentException(what + " must not be blank");
		}
		return value;
	}

	private static String check(String value, Pattern pattern, String what, String example) {
		Objects.requireNonNull(value, what);
		if (!pattern.matcher(value).matches()) {
			throw new IllegalArgumentException(
					"%s must be lower case, for example '%s': %s".formatted(what, example, value));
		}
		return value;
	}

}
