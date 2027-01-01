package com.homeservice.api.ledger;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** One page of pay statements, newest period first, with the cursor of the next page. */
public record PayStatementPage(List<PayStatementView> items, @Nullable String nextCursor) {

	public PayStatementPage {
		items = List.copyOf(items);
	}

}
