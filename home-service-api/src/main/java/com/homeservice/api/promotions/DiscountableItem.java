package com.homeservice.api.promotions;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import com.homeservice.api.billing.InvoiceItem;

/**
 * The invoice items a discount may take from (promotions.yaml DiscountableItem, Q6). Never a
 * late-cancellation fee, damage recovery, a tip or a payment fee (Q7).
 * <p>
 * OPEN-QUESTION (P1.Q0-C, Q6 and Q7; https://github.com/zekariass/home-service/pull/98): which items
 * a discount may take from. Placeholder: these four, as the contract proposes.
 */
public enum DiscountableItem {

	VISIT, MONTHLY_FEE, OVERTIME, EXTENSION;

	/** What service credit takes from: every discountable item (promotions.yaml Q6). */
	static final Set<DiscountableItem> CREDIT_ITEMS = EnumSet.allOf(DiscountableItem.class);

	/** The discountable item a billing line charges for, if it is one. */
	public static Optional<DiscountableItem> of(InvoiceItem item) {
		for (DiscountableItem candidate : values()) {
			if (candidate.name().equals(item.name())) {
				return Optional.of(candidate);
			}
		}
		return Optional.empty();
	}

}
