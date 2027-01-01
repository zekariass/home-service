package com.homeservice.api.ledger;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * One page of payout methods, batches or items, with the cursor of the next page.
 *
 * @param items the page's items
 * @param nextCursor the cursor of the next page; {@code null} on the last page
 */
public record PayoutPage<T>(List<T> items, @Nullable String nextCursor) {

	public PayoutPage {
		items = List.copyOf(items);
	}

}
