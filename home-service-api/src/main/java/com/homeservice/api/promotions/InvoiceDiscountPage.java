package com.homeservice.api.promotions;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A page of discounts, newest first; {@code nextCursor} is absent on the last page. */
public record InvoiceDiscountPage(List<InvoiceDiscountView> items, @Nullable String nextCursor) {

	public InvoiceDiscountPage {
		items = List.copyOf(items);
	}

}
