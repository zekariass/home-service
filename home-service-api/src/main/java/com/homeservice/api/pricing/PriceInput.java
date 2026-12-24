package com.homeservice.api.pricing;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

import com.homeservice.api.catalogue.forms.PricingDimensions;

/**
 * What a price is calculated from: the variant, the pricing dimensions and the conditions. Price
 * rules read only these, never form answers or labels (Design §5.6).
 *
 * @param variantCode the service variant, for example {@code regular}; the price book must price
 * it
 * @param dimensions the pricing dimensions, for example from {@link
 * com.homeservice.api.catalogue.AnsweredForm#dimensions()}
 * @param conditions the conditions that hold, see {@link PriceCondition}
 */
public record PriceInput(String variantCode, PricingDimensions dimensions, Set<PriceCondition> conditions) {

	public PriceInput {
		Objects.requireNonNull(variantCode, "variantCode");
		Objects.requireNonNull(dimensions, "dimensions");
		conditions = conditions.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(conditions));
	}

	/** An input without conditions. */
	public static PriceInput of(String variantCode, PricingDimensions dimensions) {
		return new PriceInput(variantCode, dimensions, Set.of());
	}

	/** The dimension keys only: their values describe a customer's home and stay out of logs. */
	@Override
	public String toString() {
		return "PriceInput[variantCode=" + variantCode + ", dimensions=" + dimensions.values().keySet()
				+ ", conditions=" + EnumSet.copyOf(conditionsOrNone()) + "]";
	}

	private Set<PriceCondition> conditionsOrNone() {
		return conditions.isEmpty() ? EnumSet.noneOf(PriceCondition.class) : conditions;
	}

}
