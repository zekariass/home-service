package com.homeservice.api.shared.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * An explicit rounding rule for one currency: round to a multiple of {@code increment} using
 * {@code mode}, then express the result at the currency's exponent. There is no default rule and
 * no default rounding mode: every caller states both (Design §10.6 says rounding is configured and
 * applied explicitly in the backend).
 * <p>
 * Two kinds of rule:
 * <ul>
 * <li>{@link #toMinorUnit}: round to the currency's own precision, for example 0.01 ETB or 1 UGX.
 * </li>
 * <li>{@link #toIncrement}: customer-facing rounding to a coarser step, for example to the nearest
 * 1 ETB (result {@code 1250.00}) or 100 UGX (result {@code 85100}). The increment must be a
 * positive multiple of the currency's minor unit, so 0.05 ETB is allowed and 0.5 UGX is not.</li>
 * </ul>
 * <p>
 * OPEN-QUESTION: (https://github.com/zekariass/home-service/pull/9, open question 1) Design §10.6 makes customer-facing rounding
 * configurable per market but does not set the increment or rounding mode for Ethiopia or Uganda,
 * and the market configuration has no rounding fields yet. Until the owner decides, callers must
 * pass both explicitly; nothing in the code base picks a business default.
 *
 * @param currency the currency whose amounts this rule rounds
 * @param increment the step to round to, a positive multiple of the currency's minor unit; stored
 * without trailing zeros
 * @param mode how to round an amount that falls between two steps, including negative amounts
 * (for example {@code HALF_UP} rounds -2.5 to -3 and {@code CEILING} rounds it to -2)
 */
public record MoneyRounding(CurrencyDefinition currency, BigDecimal increment, RoundingMode mode) {

	public MoneyRounding {
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(increment, "increment");
		Objects.requireNonNull(mode, "mode");
		if (increment.signum() <= 0) {
			throw new IllegalArgumentException("Rounding increment must be positive: " + increment);
		}
		// Normalised, so that rules for 0.05 and 0.050 (or 100 and 1E+2) are equal.
		increment = increment.stripTrailingZeros();
		if (increment.scale() < 0) {
			increment = increment.setScale(0);
		}
		if (increment.scale() > currency.exponent()) {
			throw new IllegalArgumentException("Rounding increment " + increment.toPlainString()
					+ " is finer than the minor unit of " + currency.code() + " (exponent " + currency.exponent()
					+ ")");
		}
	}

	/** Round to the currency's own precision (its exponent), for example 0.01 ETB or 1 UGX. */
	public static MoneyRounding toMinorUnit(CurrencyDefinition currency, RoundingMode mode) {
		return new MoneyRounding(currency, currency.minorUnit(), mode);
	}

	/** Round to a multiple of {@code increment}, for example 1 ETB or 100 UGX. */
	public static MoneyRounding toIncrement(CurrencyDefinition currency, BigDecimal increment, RoundingMode mode) {
		return new MoneyRounding(currency, increment, mode);
	}

	/**
	 * Rounds an amount of this rule's currency. The result's scale is the currency's exponent.
	 * @throws ArithmeticException if the mode is {@code UNNECESSARY} and the amount is not already
	 * a multiple of the increment
	 */
	BigDecimal apply(BigDecimal amount) {
		return amount.divide(increment, 0, mode).multiply(increment).setScale(currency.exponent(), RoundingMode.UNNECESSARY);
	}

	/**
	 * Divides an amount and rounds the quotient once, to a multiple of the increment, so the result
	 * never carries an intermediate rounding error.
	 */
	BigDecimal divide(BigDecimal amount, BigDecimal divisor) {
		return amount.divide(divisor.multiply(increment), 0, mode)
			.multiply(increment)
			.setScale(currency.exponent(), RoundingMode.UNNECESSARY);
	}

}
