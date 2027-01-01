package com.homeservice.api.fulfilment.web;

import java.time.Instant;
import java.time.LocalDate;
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
import com.homeservice.api.fulfilment.CustomerRatingView;
import com.homeservice.api.fulfilment.CustomerVisitCompletionView;
import com.homeservice.api.fulfilment.CustomerVisitView;
import com.homeservice.api.fulfilment.GpsFallbackReason;
import com.homeservice.api.fulfilment.GpsFixSource;
import com.homeservice.api.fulfilment.GpsFixView;
import com.homeservice.api.fulfilment.NoAccessReason;
import com.homeservice.api.fulfilment.NoAccessReportStatus;
import com.homeservice.api.fulfilment.ProviderRatingSummaryView;
import com.homeservice.api.fulfilment.ProviderVisitView;
import com.homeservice.api.fulfilment.RatingAspect;
import com.homeservice.api.fulfilment.RatingModerationReason;
import com.homeservice.api.fulfilment.RatingVisibility;
import com.homeservice.api.fulfilment.StaffConfirmationChannel;
import com.homeservice.api.fulfilment.StaffRatingPage;
import com.homeservice.api.fulfilment.StaffRatingView;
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


	// Ratings (P1.E1b)

	/** Contract schema {@code RatingAspectScore}. */
	record RatingAspectScoreResponse(String code, int score) {

		static List<RatingAspectScoreResponse> from(List<RatingAspect> aspects) {
			return aspects.stream().map(aspect -> new RatingAspectScoreResponse(aspect.code(), aspect.score())).toList();
		}

	}

	/** Contract schema {@code CustomerRating}. The feedback is never shown by {@code toString}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerRatingResponse(UUID id, UUID occurrenceId, int overall, List<RatingAspectScoreResponse> aspects,
			@Nullable String feedback, Instant submittedAt) {

		static CustomerRatingResponse from(CustomerRatingView view) {
			return new CustomerRatingResponse(view.id(), view.occurrenceId(), view.overall(),
					RatingAspectScoreResponse.from(view.aspects()), view.feedback(), view.submittedAt());
		}

		@Override
		public String toString() {
			return "CustomerRatingResponse[id=" + this.id + ", <hidden>]";
		}

	}

	/** Contract schema {@code AdminRating}. The feedback is never shown by {@code toString}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminRatingResponse(UUID id, UUID occurrenceId, UUID customerId, List<UUID> providerIds, int overall,
			List<RatingAspectScoreResponse> aspects, @Nullable String feedback, Instant submittedAt,
			RatingVisibility visibility, @Nullable UUID moderatedByStaffId, @Nullable Instant moderatedAt,
			@Nullable RatingModerationReason moderationReason, long lockVersion) {

		static AdminRatingResponse from(StaffRatingView view) {
			return new AdminRatingResponse(view.id(), view.occurrenceId(), view.customerId(), view.providerIds(),
					view.overall(), RatingAspectScoreResponse.from(view.aspects()), view.feedback(), view.submittedAt(),
					view.visibility(), view.moderatedByStaffId(), view.moderatedAt(), view.moderationReason(),
					view.lockVersion());
		}

		@Override
		public String toString() {
			return "AdminRatingResponse[id=" + this.id + ", <hidden>]";
		}

	}

	/** Contract schema {@code AdminRatingPage}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminRatingPageResponse(List<AdminRatingResponse> items, @Nullable String nextCursor) {

		static AdminRatingPageResponse from(StaffRatingPage page) {
			return new AdminRatingPageResponse(page.items().stream().map(AdminRatingResponse::from).toList(),
					(page.next() != null) ? RatingCursors.encode(page.next()) : null);
		}

	}

	/** Contract schema {@code RatingCountBand}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record RatingCountBandResponse(int min, @Nullable Integer max) {
	}

	/** {@code MyProviderRatingSummary.aspects} items. */
	record RatingAspectAverageResponse(String code, String average) {
	}

	/** Contract schema {@code MyProviderRatingSummary}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyProviderRatingSummaryResponse(@Nullable LocalDate publishedOn, int periodDays, int minimumRatingCount,
			int batchSize, boolean belowMinimumCount, @Nullable RatingCountBandResponse ratingCountBand,
			@Nullable String overallAverage, @Nullable List<RatingAspectAverageResponse> aspects) {

		static MyProviderRatingSummaryResponse from(ProviderRatingSummaryView view) {
			ProviderRatingSummaryView.CountBand band = view.ratingCountBand();
			return new MyProviderRatingSummaryResponse(view.publishedOn(), view.periodDays(), view.minimumRatingCount(),
					view.batchSize(), view.belowMinimumCount(),
					(band != null) ? new RatingCountBandResponse(band.min(), band.max()) : null, view.overallAverage(),
					view.belowMinimumCount() ? null
							: view.aspects()
								.stream()
								.map(aspect -> new RatingAspectAverageResponse(aspect.code(), aspect.average()))
								.toList());
		}

	}

	// The customer's visit and the provider's day (P1.E1b)

	/**
	 * Contract schema {@code CustomerVisitProvider}: {@code photoUrl} stays absent until the provider
	 * module publishes a read of a profile photo URL (Follow-ups of P1.E1b).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerVisitProviderResponse(String firstName, AssignmentRole role, @Nullable String photoUrl) {
	}

	/** Contract schema {@code CustomerCheckIn}. */
	record CustomerCheckInResponse(Instant checkedInAt, CheckInMethod method) {
	}

	/** Contract schema {@code CustomerVisitRatingState}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerVisitRatingStateResponse(boolean rated, boolean canRate, @Nullable Instant rateBy,
			@Nullable List<String> aspects) {
	}

	/** Contract schema {@code CustomerVisit}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerVisitResponse(UUID occurrenceId, @Nullable UUID agreementId, OccurrenceStatus occurrenceStatus,
			Instant startsAt, Instant endsAt, String timeZone, List<CustomerVisitProviderResponse> providers,
			@Nullable CustomerCheckInResponse checkIn, @Nullable Instant startedAt, @Nullable Instant completedAt,
			@Nullable Instant completionConfirmedAt, CompletionPhotoConsentResponse completionPhotoConsent,
			CustomerVisitRatingStateResponse rating) {

		static CustomerVisitResponse from(CustomerVisitView view) {
			CustomerVisitView.CheckIn checkIn = view.checkIn();
			CustomerVisitView.RatingState rating = view.rating();
			return new CustomerVisitResponse(view.occurrenceId(), view.agreementId(), view.occurrenceStatus(),
					view.startsAt(), view.endsAt(), view.timeZone().getId(),
					view.providers()
						.stream()
						.map(provider -> new CustomerVisitProviderResponse(provider.firstName(), provider.role(), null))
						.toList(),
					(checkIn != null) ? new CustomerCheckInResponse(checkIn.checkedInAt(), checkIn.method()) : null,
					view.startedAt(), view.completedAt(), view.completionConfirmedAt(),
					CompletionPhotoConsentResponse.from(view.photoConsent()),
					new CustomerVisitRatingStateResponse(rating.rated(), rating.canRate(), rating.rateBy(),
							rating.aspects()));
		}

	}

	/** The media types of contract schema {@code CompletionPhoto}. */
	enum CompletionPhotoContentType {

		IMAGE_JPEG("image/jpeg"), IMAGE_PNG("image/png");

		private final String mediaType;

		CompletionPhotoContentType(String mediaType) {
			this.mediaType = mediaType;
		}

		@JsonValue
		String mediaType() {
			return this.mediaType;
		}

	}

	/**
	 * Contract schema {@code CompletionPhoto}: a short-lived download URL, a secret never logged. None
	 * are returned until completion photo uploads exist (Follow-ups of P1.E1b).
	 */
	record CompletionPhotoResponse(UUID id, CompletionPhotoContentType contentType, String url, Instant urlExpiresAt) {

		@Override
		public String toString() {
			return "CompletionPhotoResponse[id=" + this.id + ", <hidden>]";
		}

	}

	/** Contract schema {@code CustomerVisitCompletion}: no photos until completion photo uploads exist. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerVisitCompletionResponse(UUID occurrenceId, Instant completedAt, @Nullable String noteForCustomer,
			List<CompletionPhotoResponse> photos, @Nullable Instant confirmedAt) {

		static CustomerVisitCompletionResponse from(CustomerVisitCompletionView view) {
			return new CustomerVisitCompletionResponse(view.occurrenceId(), view.completedAt(), view.noteForCustomer(),
					List.of(), view.confirmedAt());
		}

		@Override
		public String toString() {
			return "CustomerVisitCompletionResponse[occurrenceId=" + this.occurrenceId + ", <hidden>]";
		}

	}

	/** Contract schema {@code MyProviderVisitList}. */
	record MyProviderVisitListResponse(List<MyProviderVisitResponse> items) {

		static MyProviderVisitListResponse from(List<ProviderVisitView> views) {
			return new MyProviderVisitListResponse(views.stream().map(MyProviderVisitResponse::from).toList());
		}

	}

}
