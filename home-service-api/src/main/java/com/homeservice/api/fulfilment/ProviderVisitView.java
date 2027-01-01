package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/**
 * A visit as its assigned provider sees it (fulfilment.yaml MyProviderVisit): progress only. Never the
 * check-in code, a location or the customer's rating.
 * @param checkIn the accepted check-in, if any
 * @param completionPhotoCount photos named at completion, or uploaded so far (always 0 in P1.E1a)
 * @param completionPhotosAllowed whether completion photos are allowed (always false in P1.E1a: no
 * service is configured for them, Q9)
 * @param noAccessReport the lead's latest no-access report, if any
 * @param allowedActions what the provider can do now (only the lead can do anything)
 */
public record ProviderVisitView(UUID occurrenceId, OccurrenceStatus occurrenceStatus, Instant startsAt, Instant endsAt,
		ZoneId timeZone, AssignmentRole role, Instant checkInOpensAt, Instant checkInClosesAt,
		@Nullable Instant departedAt, @Nullable CheckIn checkIn, @Nullable Instant startedAt,
		@Nullable Instant completedAt, int completionPhotoCount, boolean completionPhotosAllowed,
		@Nullable NoAccess noAccessReport, Set<VisitAction> allowedActions) {

	public ProviderVisitView {
		// In the enum's order, so that answers are stable.
		allowedActions = allowedActions.isEmpty() ? Set.of()
				: Collections.unmodifiableSet(EnumSet.copyOf(allowedActions));
	}

	/** The latest no-access report as the provider sees it. */
	public record NoAccess(NoAccessReason reason, Instant reportedAt, NoAccessReportStatus decision) {

	}

	/** The accepted check-in as the provider sees it. */
	public record CheckIn(CheckInMethod method, Instant checkedInAt, CheckInVerification verification) {

	}

}
