package com.homeservice.api.promotions;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A page of promotions, newest first; {@code nextCursor} is absent on the last page. */
public record PromotionPage(List<PromotionView> items, @Nullable String nextCursor) {

	public PromotionPage {
		items = List.copyOf(items);
	}

}
