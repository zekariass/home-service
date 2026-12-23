package com.homeservice.api.shared.reference;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A customer-facing reference code in canonical form, for example {@code RQ-7K3M-9QXC}: prefix,
 * then the body in two groups of four. Always well-formed with a valid check character. Get one
 * from {@link ReferenceCodeFormat#parse} (user input) or {@link ReferenceCodeGenerator#next} (new
 * records).
 *
 * @param value the canonical form, as stored and shown
 */
public record ReferenceCode(String value) {

	private static final Pattern CANONICAL = Pattern
		.compile("[A-Z]{2,4}-[" + CrockfordBase32.ALPHABET + "]{4}-[" + CrockfordBase32.ALPHABET + "]{4}");

	public ReferenceCode {
		Objects.requireNonNull(value, "value");
		if (!CANONICAL.matcher(value).matches()
				|| !CrockfordBase32.hasValidCheckCharacter(body(value).replace("-", ""))) {
			throw new IllegalArgumentException("Not a canonical reference code: " + value);
		}
	}

	/** The prefix naming the kind of record, for example {@code RQ}. */
	public String prefix() {
		return value.substring(0, value.indexOf('-'));
	}

	@Override
	public String toString() {
		return value;
	}

	private static String body(String value) {
		return value.substring(value.indexOf('-') + 1);
	}

}
