package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A page of ratings, newest first ({@code listAdminRatings}).
 * @param next the position after the page's last item, when there is a next page
 */
public record StaffRatingPage(List<StaffRatingView> items, @Nullable Position next) {

	public StaffRatingPage {
		items = List.copyOf(items);
	}

	/** A position in the newest-first list: the last item's submission time and ID. */
	public record Position(Instant submittedAt, UUID id) {
	}

}
