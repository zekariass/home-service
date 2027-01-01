package com.homeservice.api.ledger;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** One page of earnings, newest work first, with the cursor of the next page (none on the last). */
public record EarningPage(List<EarningView> items, @Nullable String nextCursor) {

	public EarningPage {
		items = List.copyOf(items);
	}

}
