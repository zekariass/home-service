package com.homeservice.api.shared.reference;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * The reference code format for one kind of record, identified by its prefix. Each module declares
 * a constant, for example {@code ReferenceCodeFormat.withPrefix("RQ")} for requests.
 */
public final class ReferenceCodeFormat {

	/** Random symbols in the body; the body adds one check character. */
	static final int RANDOM_LENGTH = 7;

	static final int BODY_LENGTH = RANDOM_LENGTH + 1;

	private static final Pattern PREFIX = Pattern.compile("[A-Z]{2,4}");

	private final String prefix;

	private ReferenceCodeFormat(String prefix) {
		this.prefix = prefix;
	}

	/**
	 * The format with this prefix: 2 to 4 upper-case letters.
	 * @throws IllegalArgumentException if the prefix is not 2 to 4 upper-case letters
	 */
	public static ReferenceCodeFormat withPrefix(String prefix) {
		Objects.requireNonNull(prefix, "prefix");
		if (!PREFIX.matcher(prefix).matches()) {
			throw new IllegalArgumentException("Reference prefix must be 2 to 4 upper-case letters: " + prefix);
		}
		return new ReferenceCodeFormat(prefix);
	}

	public String prefix() {
		return prefix;
	}

	/** A new random code. Use {@link ReferenceCodeGenerator#next} to get one that is not taken. */
	public ReferenceCode generate(RandomGenerator random) {
		StringBuilder payload = new StringBuilder(RANDOM_LENGTH);
		for (int i = 0; i < RANDOM_LENGTH; i++) {
			payload.append(CrockfordBase32.ALPHABET.charAt(random.nextInt(CrockfordBase32.RADIX)));
		}
		return canonical(payload.append(CrockfordBase32.checkCharacter(payload)).toString());
	}

	/**
	 * Reads a code as a person typed or said it: case, spaces and hyphens are ignored, the prefix
	 * may be left out, and O, I and L are read as 0, 1 and 1.
	 * @return the code, or empty if the input is not a code of this format or its check character
	 * is wrong
	 */
	public Optional<ReferenceCode> parse(String input) {
		String compact = input.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
		if (compact.length() == prefix.length() + BODY_LENGTH && compact.startsWith(prefix)) {
			compact = compact.substring(prefix.length());
		}
		if (compact.length() != BODY_LENGTH) {
			return Optional.empty();
		}
		StringBuilder body = new StringBuilder(BODY_LENGTH);
		for (int i = 0; i < compact.length(); i++) {
			char symbol = CrockfordBase32.normalise(compact.charAt(i));
			if (CrockfordBase32.valueOf(symbol) < 0) {
				return Optional.empty();
			}
			body.append(symbol);
		}
		if (!CrockfordBase32.hasValidCheckCharacter(body)) {
			return Optional.empty();
		}
		return Optional.of(canonical(body.toString()));
	}

	private ReferenceCode canonical(String body) {
		return new ReferenceCode(prefix + "-" + body.substring(0, 4) + "-" + body.substring(4));
	}

	@Override
	public String toString() {
		return "ReferenceCodeFormat[" + prefix + "]";
	}

}
