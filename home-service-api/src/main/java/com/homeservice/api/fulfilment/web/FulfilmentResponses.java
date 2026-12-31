package com.homeservice.api.fulfilment.web;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.fulfilment.Attendance;
import com.homeservice.api.fulfilment.CheckInCodeView;
import com.homeservice.api.fulfilment.CheckInMethod;
import com.homeservice.api.fulfilment.CheckInVerification;
import com.homeservice.api.fulfilment.GpsFallbackReason;
import com.homeservice.api.fulfilment.GpsFixSource;
import com.homeservice.api.fulfilment.GpsFixView;
import com.homeservice.api.fulfilment.NoAccessReason;
import com.homeservice.api.fulfilment.NoAccessReportStatus;
import com.homeservice.api.fulfilment.ProviderVisitView;
import com.homeservice.api.fulfilment.RatingVisibility;
import com.homeservice.api.fulfilment.StaffConfirmationChannel;
import com.homeservice.api.fulfilment.StaffVisitView;
import com.homeservice.api.fulfilment.VisitAction;
import com.homeservice.api.fulfilment.VisitAlertKind;
import com.homeservice.api.fulfilment.VisitAlertOutcome;
import com.homeservice.api.fulfilment.VisitAlertStatus;
import com.homeservice.api.fulfilment.VisitAlertView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;

/**
 * The response bodies of the fulfilment operations of P1.E1a and P1.E1b, mapped by hand from the module's
 * views. An optional property without a value is left out.
 */
final class FulfilmentResponses {

	private FulfilmentResponses() {
	}

	/** Contract schema {@code VisitWithheldSection}. */
	enum VisitWithheldSection {

		RATING

	}

	/** {@code CustomerCheckInCode.disabled}: present, and true, only once the visit's total cap was reached. */
	enum Disabled {

		TRUE;

		@JsonValue
		boolean value() {
			return true;
		}

	}

	/** Contract schema {@code MyCheckIn}. */
	record MyCheckInResponse(CheckInMethod method, Instant checkedInAt, CheckInVerification verification) {

		static MyCheckInResponse from(ProviderVisitView.CheckIn checkIn) {
			return new MyCheckInResponse(checkIn.method(), checkIn.checkedInAt(), checkIn.verification());
		}

	}

	/** Contract schema {@code MyNoAccessReport}. */
	record MyNoAccessReportResponse(NoAccessReason reason, Instant reportedAt, NoAccessReportStatus decision) {

		static @Nullable MyNoAccessReportResponse from(ProviderVisitView.@Nullable NoAccess report) {
			return (report != null) ? new MyNoAccessReportResponse(report.reason(), report.reportedAt(), report.decision())
					: null;
		}

	}

	/** Contract schema {@code MyProviderVisit}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyProviderVisitResponse(UUID occurrenceId, OccurrenceStatus occurrenceStatus, Instant startsAt,
			Instant endsAt, String timeZone, AssignmentRole role, Instant checkInOpensAt, Instant checkInClosesAt,
			@Nullable Instant departedAt, @Nullable MyCheckInResponse checkIn, @Nullable Instant startedAt,
			@Nullable Instant completedAt, @Nullable Integer completionPhotoCount,
			@Nullable Boolean completionPhotosAllowed, @Nullable MyNoAccessReportResponse noAccessReport,
			Set<VisitAction> allowedActions) {

		static MyProviderVisitResponse from(ProviderVisitView view) {
			ProviderVisitView.CheckIn checkIn = view.checkIn();
			return new MyProviderVisitResponse(view.occurrenceId(), view.occurrenceStatus(), view.startsAt(),
					view.endsAt(), view.timeZone().getId(), view.role(), view.checkInOpensAt(), view.checkInClosesAt(),
					view.departedAt(), (checkIn != null) ? MyCheckInResponse.from(checkIn) : null, view.startedAt(),
					view.completedAt(), view.completionPhotoCount(), view.completionPhotosAllowed(),
					MyNoAccessReportResponse.from(view.noAccessReport()), view.allowedActions());
		}

	}

	/** Contract schema {@code CustomerCheckInCode}. A secret: never logged ({@link #toString}). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerCheckInCodeResponse(String code, String qrValue, Instant validFrom, Instant validUntil,
			@Nullable Instant lockedUntil, @Nullable Disabled disabled) {

		static CustomerCheckInCodeResponse from(CheckInCodeView view) {
			return new CustomerCheckInCodeResponse(view.code(), view.qrValue(), view.validFrom(), view.validUntil(),
					view.lockedUntil(), view.disabled() ? Disabled.TRUE : null);
		}

		@Override
		public String toString() {
			return "CustomerCheckInCodeResponse[<hidden>]";
		}

	}

	/** Contract schema {@code AdminVisitAlert}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminVisitAlertResponse(UUID id, UUID occurrenceId, VisitAlertKind kind, VisitAlertStatus status,
			Instant raisedAt, @Nullable Instant acknowledgedAt, @Nullable UUID acknowledgedByStaffId,
			@Nullable Instant resolvedAt, @Nullable UUID resolvedByStaffId, @Nullable VisitAlertOutcome outcome,
			@Nullable String note, long lockVersion) {

		static AdminVisitAlertResponse from(VisitAlertView view) {
			return new AdminVisitAlertResponse(view.id(), view.occurrenceId(), view.kind(), view.status(),
					view.raisedAt(), view.acknowledgedAt(), view.acknowledgedByStaffId(), view.resolvedAt(),
					view.resolvedByStaffId(), view.outcome(), view.note(), view.lockVersion());
		}

		@Override
		public String toString() {
			return "AdminVisitAlertResponse[id=" + this.id + ", kind=" + this.kind + ", status=" + this.status + "]";
		}

	}

	/** Contract schema {@code AdminVisitAssignment}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminVisitAssignmentResponse(UUID assignmentId, UUID providerId, @Nullable String displayName,
			AssignmentRole role, Attendance attendance) {

		static AdminVisitAssignmentResponse from(StaffVisitView.Member member) {
			return new AdminVisitAssignmentResponse(member.assignmentId(), member.providerId(), member.displayName(),
					member.role(), member.attendance());
		}

	}

	/** Contract schema {@code GpsEvidence}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record GpsEvidenceResponse(UUID fixId, boolean delayed, Instant receivedAt, int distanceMeters, int accuracyMeters,
			Instant fixedAt, @Nullable GpsFallbackReason reason, Instant locationRetainedUntil) {

		static GpsEvidenceResponse from(StaffVisitView.GpsEvidence gps) {
			return new GpsEvidenceResponse(gps.fixId(), gps.delayed(), gps.receivedAt(), gps.distanceMeters(),
					gps.accuracyMeters(), gps.fixedAt(), gps.reason(), gps.locationRetainedUntil());
		}

	}

	/** Contract schema {@code AdminCheckIn}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminCheckInResponse(UUID id, CheckInMethod method, Instant checkedInAt, @Nullable Instant recordedAt,
			@Nullable Boolean late, @Nullable UUID recordedByStaffId,
			@Nullable StaffConfirmationChannel confirmedThrough, @Nullable GpsEvidenceResponse gps,
			CheckInVerification verification, @Nullable UUID decidedByStaffId, @Nullable Instant decidedAt,
			@Nullable String note) {

		static AdminCheckInResponse from(StaffVisitView.CheckIn checkIn) {
			StaffVisitView.GpsEvidence gps = checkIn.gps();
			return new AdminCheckInResponse(checkIn.id(), checkIn.method(), checkIn.checkedInAt(), checkIn.recordedAt(),
					checkIn.late(), checkIn.recordedByStaffId(), checkIn.confirmedThrough(),
					(gps != null) ? GpsEvidenceResponse.from(gps) : null, checkIn.verification(),
					checkIn.decidedByStaffId(), checkIn.decidedAt(), checkIn.note());
		}

	}

	/** Contract schema {@code AdminCheckInAttempts}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminCheckInAttemptsResponse(int wrongAttempts, @Nullable Instant lockedUntil,
			boolean codeCheckInDisabled) {

		static AdminCheckInAttemptsResponse from(StaffVisitView.Attempts attempts) {
			return new AdminCheckInAttemptsResponse(attempts.wrongAttempts(), attempts.lockedUntil(),
					attempts.codeCheckInDisabled());
		}

	}

	/** Contract schema {@code AdminNoAccessReport}. The note is free text: never logged ({@link #toString}). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminNoAccessReportResponse(UUID id, NoAccessReason reason, Instant reportedAt, @Nullable String note,
			@Nullable GpsEvidenceResponse gps, NoAccessReportStatus decision, @Nullable UUID decidedByStaffId,
			@Nullable Instant decidedAt) {

		static AdminNoAccessReportResponse from(StaffVisitView.NoAccess report) {
			StaffVisitView.GpsEvidence gps = report.gps();
			return new AdminNoAccessReportResponse(report.id(), report.reason(), report.reportedAt(), report.note(),
					(gps != null) ? GpsEvidenceResponse.from(gps) : null, report.decision(), report.decidedByStaffId(),
					report.decidedAt());
		}

		@Override
		public String toString() {
			return "AdminNoAccessReportResponse[id=" + this.id + ", decision=" + this.decision + "]";
		}

	}

	/** Contract schema {@code AdminVisitCompletion}. The customer's confirmation comes with P1.E1b. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminVisitCompletionResponse(Instant completedAt, @Nullable Instant recordedAt,
			@Nullable UUID recordedByStaffId, @Nullable String noteForCustomer, int photoCount,
			@Nullable Instant customerConfirmedAt) {

		static AdminVisitCompletionResponse from(StaffVisitView.Completion completion) {
			return new AdminVisitCompletionResponse(completion.completedAt(), completion.recordedAt(),
					completion.recordedByStaffId(), completion.noteForCustomer(), completion.photoCount(),
					completion.customerConfirmedAt());
		}

	}

	/** Contract schema {@code CompletionPhotoConsent}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CompletionPhotoConsentResponse(boolean granted, @Nullable Instant decidedAt) {

		static CompletionPhotoConsentResponse from(StaffVisitView.PhotoConsent consent) {
			return new CompletionPhotoConsentResponse(consent.granted(), consent.decidedAt());
		}

	}

	/** Contract schema {@code AdminVisitRating}. */
	record AdminVisitRatingResponse(UUID ratingId, int overall, RatingVisibility visibility) {

		static @Nullable AdminVisitRatingResponse from(StaffVisitView.@Nullable Rating rating) {
			return (rating != null) ? new AdminVisitRatingResponse(rating.ratingId(), rating.overall(), rating.visibility())
					: null;
		}

	}

	/**
	 * Contract schema {@code AdminVisit}. Without {@code fulfilment.view-ratings} the rating is
	 * withheld, whether or not there is one.
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminVisitResponse(UUID occurrenceId, UUID agreementId, UUID payerCustomerId, UUID recipientCustomerId,
			String serviceCode, OccurrenceStatus occurrenceStatus, Instant startsAt, Instant endsAt, String timeZone,
			List<AdminVisitAssignmentResponse> assignments, @Nullable Instant departedAt,
			@Nullable AdminCheckInResponse checkIn, AdminCheckInAttemptsResponse checkInAttempts,
			@Nullable Instant startedAt, @Nullable AdminVisitCompletionResponse completion,
			CompletionPhotoConsentResponse completionPhotoConsent, List<AdminNoAccessReportResponse> noAccessReports,
			List<AdminVisitAlertResponse> alerts, @Nullable AdminVisitRatingResponse rating,
			@Nullable Set<VisitWithheldSection> withheld, long lockVersion) {

		static AdminVisitResponse from(StaffVisitView view, boolean viewRatings) {
			StaffVisitView.CheckIn checkIn = view.checkIn();
			StaffVisitView.Completion completion = view.completion();
			return new AdminVisitResponse(view.occurrenceId(), view.agreementId(), view.payerCustomerId(),
					view.recipientCustomerId(), view.serviceCode(), view.occurrenceStatus(), view.startsAt(),
					view.endsAt(), view.timeZone().getId(),
					view.assignments().stream().map(AdminVisitAssignmentResponse::from).toList(), view.departedAt(),
					(checkIn != null) ? AdminCheckInResponse.from(checkIn) : null,
					AdminCheckInAttemptsResponse.from(view.checkInAttempts()), view.startedAt(),
					(completion != null) ? AdminVisitCompletionResponse.from(completion) : null,
					CompletionPhotoConsentResponse.from(view.photoConsent()),
					view.noAccessReports().stream().map(AdminNoAccessReportResponse::from).toList(),
					view.alerts().stream().map(AdminVisitAlertResponse::from).toList(),
					viewRatings ? AdminVisitRatingResponse.from(view.rating()) : null,
					viewRatings ? null : Set.of(VisitWithheldSection.RATING), view.lockVersion());
		}

	}

	/** Contract schema {@code AdminGpsFix}. Personal data: never logged ({@link #toString}). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminGpsFixResponse(UUID fixId, UUID occurrenceId, GpsFixSource source, @Nullable UUID sourceId, double latitude,
			double longitude, Instant receivedAt, int accuracyMeters, Instant fixedAt, int distanceMeters,
			Instant retainedUntil) {

		static AdminGpsFixResponse from(GpsFixView view) {
			return new AdminGpsFixResponse(view.fixId(), view.occurrenceId(), view.source(), view.sourceId(),
					view.latitude().doubleValue(), view.longitude().doubleValue(), view.receivedAt(),
					view.accuracyMeters(), view.fixedAt(), view.distanceMeters(), view.retainedUntil());
		}

		@Override
		public String toString() {
			return "AdminGpsFixResponse[fixId=" + this.fixId + "]";
		}

	}

	/** Contract schema {@code AdminGpsFixList}. */
	record AdminGpsFixListResponse(List<AdminGpsFixResponse> items) {

	}

}
