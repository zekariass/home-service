package com.homeservice.api.fulfilment.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.fulfilment.RatingService;
import com.homeservice.api.fulfilment.RatingVisibility;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * Staff's ratings in Admin (fulfilment.yaml {@code listAdminRatings}, {@code moderateAdminRating}):
 * {@code fulfilment.view-ratings} to read them with their feedback, and
 * {@code fulfilment.moderate-ratings} as well to hide or restore one, in the market named by
 * {@code X-Market}.
 */
@RestController
class AdminRatingController {

	/** booking.yaml {@code Limit}: the default page size. */
	private static final int DEFAULT_LIMIT = 50;

	private final RatingService ratings;

	private final FulfilmentCallers callers;

	AdminRatingController(RatingService ratings, FulfilmentCallers callers) {
		this.ratings = ratings;
		this.callers = callers;
	}

	@GetMapping("/api/v1/admin/ratings")
	FulfilmentResponses.AdminRatingPageResponse listAdminRatings(
			@RequestParam(required = false) @Min(1) @Max(100) @Nullable Integer limit,
			@RequestParam(required = false) @Size(max = 200) @Nullable String cursor,
			@RequestParam(required = false) @Nullable UUID providerId,
			@RequestParam(required = false) @Min(1) @Max(5) @Nullable Integer maxOverall,
			@RequestParam(required = false) @Nullable RatingVisibility visibility) {
		this.callers.staff(FulfilmentCallers.VIEW_RATINGS);
		return FulfilmentResponses.AdminRatingPageResponse.from(this.ratings.list(providerId, maxOverall, visibility,
				RatingCursors.decode(cursor), (limit != null) ? limit : DEFAULT_LIMIT));
	}

	@PostMapping("/api/v1/admin/ratings/{ratingId}/moderation")
	FulfilmentResponses.AdminRatingResponse moderateAdminRating(@PathVariable UUID ratingId,
			@Valid @RequestBody FulfilmentRequests.AdminRatingModerationInput body) {
		UUID staff = this.callers.staff(FulfilmentCallers.VIEW_RATINGS, FulfilmentCallers.MODERATE_RATINGS);
		return FulfilmentResponses.AdminRatingResponse.from(this.ratings.moderate(ratingId, body.lockVersion(),
				body.action(), body.reason(), body.note(), staff));
	}

}
