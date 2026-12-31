package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The customer's own rating of a visit (fulfilment.yaml {@code CustomerRating}), as given, also when
 * hidden (Q13). The feedback is free text: never logged, and {@link #toString} leaves it out.
 */
public record CustomerRatingView(UUID id, UUID occurrenceId, int overall, List<RatingAspect> aspects,
		@Nullable String feedback, Instant submittedAt) {

	public CustomerRatingView {
		aspects = List.copyOf(aspects);
	}

	@Override
	public String toString() {
		return "CustomerRatingView[id=" + this.id + ", <hidden>]";
	}

}
