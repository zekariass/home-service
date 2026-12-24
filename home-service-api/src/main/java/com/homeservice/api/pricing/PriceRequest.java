package com.homeservice.api.pricing;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

import com.homeservice.api.catalogue.AnsweredForm;

/**
 * A customer's request to price: the answered form (with its form version and pricing
 * dimensions, from {@link com.homeservice.api.catalogue.ServiceForms#answer}), the variant and the
 * conditions the caller has established.
 *
 * @param variantCode the service variant
 * @param form the answers and the form version they were given to
 * @param conditions the conditions that hold, see {@link PriceCondition}
 */
public record PriceRequest(String variantCode, AnsweredForm form, Set<PriceCondition> conditions) {

	public PriceRequest {
		Objects.requireNonNull(variantCode, "variantCode");
		Objects.requireNonNull(form, "form");
		conditions = conditions.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(conditions));
	}

	/** The service, from the form. */
	public String serviceCode() {
		return form.serviceCode();
	}

	/** What the price is calculated from. */
	public PriceInput input() {
		return new PriceInput(variantCode, form.dimensions(), conditions);
	}

	@Override
	public String toString() {
		return "PriceRequest[variantCode=" + variantCode + ", form=" + form + ", conditions=" + conditions + "]";
	}

}
