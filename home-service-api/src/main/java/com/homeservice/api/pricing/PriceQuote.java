package com.homeservice.api.pricing;

import java.util.List;
import java.util.Objects;

import com.homeservice.api.shared.money.Money;

/**
 * A calculated price with its breakdown (Design §10.6: "lines, taxes, fees, discounts, currency
 * and rounding"), and the price book version it came from. The backend calculates every price;
 * clients only display it.
 * <p>
 * The total is always the exact sum of the lines that count towards it (every line except a tax
 * already included in the price), and never negative.
 *
 * @param priceBook the price book version and content hash used
 * @param serviceCode the service
 * @param variantCode the variant priced
 * @param lines the lines in evaluation order
 * @param total what the customer pays, at the currency's precision
 * @param rounding the rounding applied
 */
public record PriceQuote(PriceBookVersion priceBook, String serviceCode, String variantCode, List<PriceLine> lines,
		Money total, PriceRounding rounding) {

	public PriceQuote {
		Objects.requireNonNull(priceBook, "priceBook");
		Objects.requireNonNull(serviceCode, "serviceCode");
		Objects.requireNonNull(variantCode, "variantCode");
		lines = List.copyOf(lines);
		Objects.requireNonNull(total, "total");
		Objects.requireNonNull(rounding, "rounding");
		Money sum = Money.zero(total.currency());
		for (PriceLine line : lines) {
			if (line.countsToTotal()) {
				sum = sum.plus(line.amount());
			}
			else if (!line.amount().currency().equals(total.currency())) {
				throw new IllegalArgumentException("Every line of a price must be in its currency");
			}
		}
		if (!sum.equals(total)) {
			throw new IllegalArgumentException("A price's total must be the sum of its lines");
		}
		if (total.isNegative()) {
			throw new IllegalArgumentException("A price cannot be negative");
		}
	}

	/** The currency of every amount. */
	public String currency() {
		return total.currency();
	}

	/** Without the amounts: a price is part of a customer's order and stays out of logs. */
	@Override
	public String toString() {
		return "PriceQuote[priceBook=" + priceBook.ref() + ", serviceCode=" + serviceCode + ", variantCode="
				+ variantCode + ", lines=" + lines.size() + ", currency=" + currency() + "]";
	}

}
