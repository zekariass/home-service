package com.homeservice.api.shared.money;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A currency as configured for the platform: its ISO 4217 code and its exponent, the number of
 * decimal places its amounts carry (Design §10.6). ETB has exponent 2, UGX has exponent 0.
 * <p>
 * Definitions come from configuration data (the markets module's currency table, through
 * {@link CurrencyDefinitions}), never from {@code java.util.Currency} or a hardcoded table, so a
 * market can be configured without a code change.
 *
 * @param code the ISO 4217 alphabetic code, three upper-case letters, for example {@code ETB}
 * @param exponent the number of decimal places, 0 to 4 (the range ISO 4217 uses)
 */
public record CurrencyDefinition(String code, int exponent) {

	/** Largest exponent ISO 4217 assigns to any currency (for example CLF and UYW). */
	public static final int MAX_EXPONENT = 4;

	private static final Pattern CODE = Pattern.compile("[A-Z]{3}");

	public CurrencyDefinition {
		Objects.requireNonNull(code, "code");
		if (!CODE.matcher(code).matches()) {
			throw new IllegalArgumentException("Currency code must be three upper-case letters (ISO 4217): " + code);
		}
		if (exponent < 0 || exponent > MAX_EXPONENT) {
			throw new IllegalArgumentException(
					"Currency exponent must be between 0 and " + MAX_EXPONENT + ": " + code + " " + exponent);
		}
	}

	/** The smallest amount of this currency, for example 0.01 for ETB and 1 for UGX. */
	public BigDecimal minorUnit() {
		return BigDecimal.ONE.movePointLeft(exponent);
	}

	static boolean isValidCode(String code) {
		return CODE.matcher(code).matches();
	}

}
