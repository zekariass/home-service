package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/**
 * A visit as staff see it (fulfilment.yaml AdminVisit). Never the check-in code or QR value, never
 * exact coordinates.
 * @param noAccessReports the lead's no-access reports, newest first
 * @param photoConsent the recipient's completion photo consent for this visit
 * @param rating the recipient's rating, if any: the web layer withholds it without
 * {@code fulfilment.view-ratings}
 * @param lockVersion the visit's version
 */
public record StaffVisitView(UUID occurrenceId, UUID agreementId, UUID payerCustomerId, UUID recipientCustomerId,
		String serviceCode, OccurrenceStatus occurrenceStatus, Instant startsAt, Instant endsAt, ZoneId timeZone,
		List<Member> assignments, @Nullable Instant departedAt, @Nullable CheckIn checkIn, Attempts checkInAttempts,
		@Nullable Instant startedAt, @Nullable Completion completion, PhotoConsent photoConsent,
		List<NoAccess> noAccessReports, List<VisitAlertView> alerts, @Nullable Rating rating, long lockVersion) {

	public StaffVisitView {
		assignments = List.copyOf(assignments);
		noAccessReports = List.copyOf(noAccessReports);
		alerts = List.copyOf(alerts);
	}

	/**
	 * A no-access report.
	 * @param note the provider's note: never log it
	 */
	public record NoAccess(UUID id, NoAccessReason reason, Instant reportedAt, @Nullable String note,
			@Nullable GpsEvidence gps, NoAccessReportStatus decision, @Nullable UUID decidedByStaffId,
			@Nullable Instant decidedAt) {

	}

	/** The recipient's completion photo consent; not granted until they decide. */
	public record PhotoConsent(boolean granted, @Nullable Instant decidedAt) {

		public static final PhotoConsent NONE = new PhotoConsent(false, null);

	}

	/** The rating of the visit, in brief. */
	public record Rating(UUID ratingId, int overall, RatingVisibility visibility) {

	}

	/** One ACCEPTED assignment of the team, with its attendance. */
	public record Member(UUID assignmentId, UUID providerId, String displayName, AssignmentRole role,
			Attendance attendance) {

	}

	/**
	 * The accepted check-in.
	 * @param note the staff note of the recording or the decision: never log it
	 */
	public record CheckIn(UUID id, CheckInMethod method, Instant checkedInAt, @Nullable Instant recordedAt, boolean late,
			@Nullable UUID recordedByStaffId, @Nullable StaffConfirmationChannel confirmedThrough,
			@Nullable GpsEvidence gps, CheckInVerification verification, @Nullable UUID decidedByStaffId,
			@Nullable Instant decidedAt, @Nullable String note) {

	}

	/** What staff see of a GPS fix without its coordinates. */
	public record GpsEvidence(UUID fixId, boolean delayed, Instant receivedAt, int distanceMeters, int accuracyMeters,
			Instant fixedAt, @Nullable GpsFallbackReason reason, Instant locationRetainedUntil) {

	}

	/** Wrong code and QR attempts (never the values tried). */
	public record Attempts(int wrongAttempts, @Nullable Instant lockedUntil, boolean codeCheckInDisabled) {

	}

	/** The completion. */
	public record Completion(Instant completedAt, @Nullable Instant recordedAt, @Nullable UUID recordedByStaffId,
			@Nullable String noteForCustomer, int photoCount, @Nullable Instant customerConfirmedAt) {

	}

}
