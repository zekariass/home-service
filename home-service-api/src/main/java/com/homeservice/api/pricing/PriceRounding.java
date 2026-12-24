package com.homeservice.api.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The rounding a price was calculated with, stored in its snapshot (Design §10.6): the
 * customer-facing increment and mode of the {@link PriceRuleType#ROUNDING} rule, and the mode
 * percentage lines are rounded to the currency's minor unit with.
 *
 * @param increment the customer-facing step, for example {@code 1} ETB or {@code 100} UGX;
 * normalised without trailing zeros
 * @param mode how the price before tax is rounded to the increment
 * @param lineMode how percentage surcharges and discounts are rounded to the minor unit
 */
public record PriceRounding(BigDecimal increment, RoundingMode mode, RoundingMode lineMode) {

	public PriceRounding {
		Objects.requireNonNull(increment, "increment");
		Objects.requireNonNull(mode, "mode");
		Objects.requireNonNull(lineMode, "lineMode");
		increment = increment.stripTrailingZeros();
		if (increment.scale() < 0) {
			increment = increment.setScale(0);
		}
	}

}
