package com.homeservice.api.pricing;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One line of a price breakdown: what one rule added, subtracted or, for a tax already included
 * in the price, showed.
 *
 * @param rule the code of the rule that made it, unique in its price book
 * @param type the rule's type
 * @param labels the line's text by language tag, from the price book, for the breakdown the
 * customer sees
 * @param quantity the units charged, for a per-unit or tiered line; otherwise {@code null}
 * @param unitAmount the amount per unit, for a per-unit or per-unit tiered line; otherwise
 * {@code null}
 * @param percent the percentage applied, for a percentage surcharge, discount or tax; otherwise
 * {@code null}. Normalised without trailing zeros.
 * @param amount the line's amount at the currency's precision: positive for charges, surcharges
 * and taxes, negative for discounts, either for rounding
 * @param informational whether the line is a tax already included in the price, shown but not
 * added to the total
 */
public record PriceLine(String rule, PriceRuleType type, Map<String, String> labels, @Nullable Long quantity,
		@Nullable Money unitAmount, @Nullable BigDecimal percent, Money amount, boolean informational) {

	public PriceLine {
		Objects.requireNonNull(rule, "rule");
		Objects.requireNonNull(type, "type");
		labels = Collections.unmodifiableMap(new TreeMap<>(labels));
		Objects.requireNonNull(amount, "amount");
		if (percent != null) {
			percent = percent.stripTrailingZeros();
			if (percent.scale() < 0) {
				percent = percent.setScale(0);
			}
		}
		if (unitAmount != null && !unitAmount.currency().equals(amount.currency())) {
			throw new IllegalArgumentException("A line's unit amount and amount must be in one currency");
		}
		if (informational && type != PriceRuleType.TAX) {
			throw new IllegalArgumentException("Only a tax line can be informational");
		}
	}

	/** Whether the line counts towards the total. */
	public boolean countsToTotal() {
		return !informational;
	}

	/** Without the amounts: a price is part of a customer's order and stays out of logs. */
	@Override
	public String toString() {
		return "PriceLine[rule=" + rule + ", type=" + type + ", informational=" + informational + "]";
	}

}
