package com.homeservice.api.shared.reference;

/**
 * Crockford's Base32 alphabet (digits and upper-case letters without I, L, O and U) and the Luhn
 * mod 32 check character over it.
 */
final class CrockfordBase32 {

	static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

	static final int RADIX = ALPHABET.length();

	private CrockfordBase32() {
	}

	static int valueOf(char symbol) {
		return ALPHABET.indexOf(symbol);
	}

	/** Maps what a person may type for a symbol to the symbol: lower case, O for 0, I and L for 1. */
	static char normalise(char typed) {
		char upper = Character.toUpperCase(typed);
		return switch (upper) {
			case 'O' -> '0';
			case 'I', 'L' -> '1';
			default -> upper;
		};
	}

	/** The Luhn mod 32 check character for a payload of alphabet symbols. */
	static char checkCharacter(CharSequence payload) {
		int sum = luhnSum(payload, 2);
		return ALPHABET.charAt((RADIX - (sum % RADIX)) % RADIX);
	}

	/** Whether the last character of {@code body} is the correct check character for the rest. */
	static boolean hasValidCheckCharacter(CharSequence body) {
		return luhnSum(body, 1) % RADIX == 0;
	}

	private static int luhnSum(CharSequence symbols, int firstFactor) {
		int factor = firstFactor;
		int sum = 0;
		for (int i = symbols.length() - 1; i >= 0; i--) {
			int addend = factor * valueOf(symbols.charAt(i));
			factor = (factor == 2) ? 1 : 2;
			sum += (addend / RADIX) + (addend % RADIX);
		}
		return sum;
	}

}
