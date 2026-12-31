package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A rating as staff with {@code fulfilment.view-ratings} see it (fulfilment.yaml {@code AdminRating}),
 * with its feedback. Free text: never logged, and {@link #toString} leaves it out.
 * @param providerIds the providers the rating counts for (the lead, and helpers recorded present)
 * @param lockVersion the rating's version, for moderation
 */
public record StaffRatingView(UUID id, UUID occurrenceId, UUID customerId, List<UUID> providerIds, int overall,
		List<RatingAspect> aspects, @Nullable String feedback, Instant submittedAt, RatingVisibility visibility,
		@Nullable UUID moderatedByStaffId, @Nullable Instant moderatedAt,
		@Nullable RatingModerationReason moderationReason, long lockVersion) {

	public StaffRatingView {
		providerIds = List.copyOf(providerIds);
		aspects = List.copyOf(aspects);
	}

	@Override
	public String toString() {
		return "StaffRatingView[id=" + this.id + ", <hidden>]";
	}

}
