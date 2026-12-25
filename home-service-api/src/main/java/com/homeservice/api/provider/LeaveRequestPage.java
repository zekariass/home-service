package com.homeservice.api.provider;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A page of leave requests, with the cursor of the next page (absent on the last). */
public record LeaveRequestPage(List<LeaveRequestView> items, @Nullable String nextCursor) {

	public LeaveRequestPage {
		items = List.copyOf(items);
	}

}
