package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/**
 * A visit as the payer or the recipient customer sees it (fulfilment.yaml {@code CustomerVisit};
 * Design §6.1 step 14, §6.5): no location, no check-in evidence and no alerts.
 * @param providers the assigned providers, lead first; empty before a provider is confirmed
 * @param checkIn when and how the provider checked in, once they have
 */
public record CustomerVisitView(UUID occurrenceId, UUID agreementId, OccurrenceStatus occurrenceStatus, Instant startsAt,
		Instant endsAt, ZoneId timeZone, List<Provider> providers, @Nullable CheckIn checkIn, @Nullable Instant startedAt,
		@Nullable Instant completedAt, @Nullable Instant completionConfirmedAt, StaffVisitView.PhotoConsent photoConsent,
		RatingState rating) {

	public CustomerVisitView {
		providers = List.copyOf(providers);
	}

	/** An assigned provider: first name and role only (the photo comes with the provider module). */
	public record Provider(String firstName, AssignmentRole role) {
	}

	public record CheckIn(Instant checkedInAt, CheckInMethod method) {
	}

	/**
	 * @param canRate whether this customer can rate the visit now (COMPLETED, in the window, not rated)
	 * @param rateBy the end of the rating window, once the visit is COMPLETED
	 * @param aspects the market's rating aspects to ask about
	 */
	public record RatingState(boolean rated, boolean canRate, @Nullable Instant rateBy, List<String> aspects) {

		public RatingState {
			aspects = List.copyOf(aspects);
		}

	}

}
