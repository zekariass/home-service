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
 * exact coordinates. The no-access reports and the rating come with P1.E1b.
 * @param lockVersion the visit's version
 */
public record StaffVisitView(UUID occurrenceId, UUID agreementId, UUID payerCustomerId, UUID recipientCustomerId,
		String serviceCode, OccurrenceStatus occurrenceStatus, Instant startsAt, Instant endsAt, ZoneId timeZone,
		List<Member> assignments, @Nullable Instant departedAt, @Nullable CheckIn checkIn, Attempts checkInAttempts,
		@Nullable Instant startedAt, @Nullable Completion completion, List<VisitAlertView> alerts, long lockVersion) {

	public StaffVisitView {
		assignments = List.copyOf(assignments);
		alerts = List.copyOf(alerts);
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
			@Nullable String noteForCustomer, int photoCount) {

	}

}
