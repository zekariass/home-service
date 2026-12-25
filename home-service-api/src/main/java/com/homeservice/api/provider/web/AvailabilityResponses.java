package com.homeservice.api.provider.web;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ApplicationChannel;
import com.homeservice.api.provider.AvailabilityCalendarView;
import com.homeservice.api.provider.AvailabilityCalendarView.DaySource;
import com.homeservice.api.provider.AvailabilityWindow;
import com.homeservice.api.provider.LeaveRequestPage;
import com.homeservice.api.provider.LeaveRequestStatus;
import com.homeservice.api.provider.LeaveRequestView;
import com.homeservice.api.provider.OwnProfileView;
import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderAvailabilityView;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionView;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.ProviderAvailabilityView.WeeklySlot;
import com.homeservice.api.provider.ProviderDocumentKind;
import com.homeservice.api.provider.ProviderDocumentList;
import com.homeservice.api.provider.ProviderDocumentStatus;
import com.homeservice.api.provider.ProviderDocumentView;
import com.homeservice.api.provider.ProviderStatus;
import com.homeservice.api.provider.ProviderView;
import com.homeservice.api.provider.web.ProviderResponses.DocumentFileResponse;
import com.homeservice.api.provider.web.ProviderResponses.ProviderActorResponse;
import com.homeservice.api.provider.web.ProviderResponses.ProviderCheckStatusResponse;
import com.homeservice.api.provider.web.ProviderResponses.ProviderPhotoResponse;

/**
 * The response bodies of provider.yaml's availability, leave and provider-app operations, mapped by
 * hand from the module's views. Optional properties are left out rather than sent as null. The
 * {@code My*} responses never carry staff-only fields (who recorded or decided what, internal
 * notes, reasons, staff IDs, document numbers), nor the home coordinates.
 */
final class AvailabilityResponses {

	private static final DateTimeFormatter TIME_OF_DAY = DateTimeFormatter.ofPattern("HH:mm");

	private AvailabilityResponses() {
	}

	static String time(LocalTime time) {
		return time.format(TIME_OF_DAY);
	}

	private static <T> @Nullable List<T> absentIfEmpty(List<T> values) {
		return values.isEmpty() ? null : values;
	}

	// Availability

	record WeeklySlotResponse(DayOfWeek day, String startTime, String endTime) {

		static WeeklySlotResponse from(WeeklySlot slot) {
			return new WeeklySlotResponse(slot.day(), time(slot.startTime()), time(slot.endTime()));
		}

	}

	record TimeSlotResponse(String startTime, String endTime) {

		static List<TimeSlotResponse> from(List<TimeSlot> slots) {
			return slots.stream().map(slot -> new TimeSlotResponse(time(slot.startTime()), time(slot.endTime()))).toList();
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminAvailabilityExceptionResponse(UUID id, LocalDate date, ExceptionKind kind,
			@Nullable List<TimeSlotResponse> slots, ProviderActorResponse createdBy, Instant createdAt) {

		static AdminAvailabilityExceptionResponse from(ExceptionView exception) {
			return new AdminAvailabilityExceptionResponse(exception.id(), exception.date(), exception.kind(),
					absentIfEmpty(TimeSlotResponse.from(exception.slots())), ProviderActorResponse.from(exception.createdBy()),
					exception.createdAt());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyAvailabilityExceptionResponse(UUID id, LocalDate date, ExceptionKind kind,
			@Nullable List<TimeSlotResponse> slots) {

		static MyAvailabilityExceptionResponse from(ExceptionView exception) {
			return new MyAvailabilityExceptionResponse(exception.id(), exception.date(), exception.kind(),
					absentIfEmpty(TimeSlotResponse.from(exception.slots())));
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminProviderAvailabilityResponse(UUID providerId, String timeZone, List<WeeklySlotResponse> weeklyPattern,
			List<AdminAvailabilityExceptionResponse> exceptions, Instant updatedAt,
			@Nullable ProviderActorResponse updatedBy, long lockVersion) {

		static AdminProviderAvailabilityResponse from(ProviderAvailabilityView availability) {
			return new AdminProviderAvailabilityResponse(availability.providerId(), availability.timeZone().getId(),
					availability.weeklyPattern().stream().map(WeeklySlotResponse::from).toList(),
					availability.exceptions().stream().map(AdminAvailabilityExceptionResponse::from).toList(),
					availability.updatedAt(), ProviderActorResponse.fromNullable(availability.updatedBy()),
					availability.lockVersion());
		}

	}

	record MyProviderAvailabilityResponse(String timeZone, List<WeeklySlotResponse> weeklyPattern,
			List<MyAvailabilityExceptionResponse> exceptions, Instant updatedAt, long lockVersion) {

		static MyProviderAvailabilityResponse from(ProviderAvailabilityView availability) {
			return new MyProviderAvailabilityResponse(availability.timeZone().getId(),
					availability.weeklyPattern().stream().map(WeeklySlotResponse::from).toList(),
					availability.exceptions().stream().map(MyAvailabilityExceptionResponse::from).toList(),
					availability.updatedAt(), availability.lockVersion());
		}

	}

	record AvailabilityWindowResponse(Instant startsAt, Instant endsAt) {

		static AvailabilityWindowResponse from(AvailabilityWindow window) {
			return new AvailabilityWindowResponse(window.startsAt(), window.endsAt());
		}

	}

	record AvailabilityDayResponse(LocalDate date, DaySource source, List<AvailabilityWindowResponse> windows) {
	}

	record AvailabilityCalendarResponse(UUID providerId, String timeZone, LocalDate from, LocalDate to,
			List<AvailabilityDayResponse> days) {

		static AvailabilityCalendarResponse from(AvailabilityCalendarView calendar) {
			return new AvailabilityCalendarResponse(calendar.providerId(), calendar.timeZone().getId(), calendar.from(),
					calendar.to(),
					calendar.days()
						.stream()
						.map(day -> new AvailabilityDayResponse(day.date(), day.source(),
								day.windows().stream().map(AvailabilityWindowResponse::from).toList()))
						.toList());
		}

	}

	// Leave

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminLeaveRequestResponse(UUID id, UUID providerId, String providerReference, LocalDate startsOn,
			LocalDate endsOn, LeaveRequestStatus status, @Nullable String note, ProviderActorResponse requestedBy,
			Instant requestedAt, @Nullable ProviderActorResponse decidedBy, @Nullable Instant decidedAt,
			@Nullable String decisionNote, @Nullable String messageToProvider, long lockVersion) {

		static AdminLeaveRequestResponse from(LeaveRequestView request) {
			return new AdminLeaveRequestResponse(request.id(), request.providerId(), request.providerReference(),
					request.startsOn(), request.endsOn(), request.status(), request.note(),
					ProviderActorResponse.from(request.requestedBy()), request.requestedAt(),
					ProviderActorResponse.fromNullable(request.decidedBy()), request.decidedAt(), request.decisionNote(),
					request.messageToProvider(), request.lockVersion());
		}

		@Override
		public String toString() {
			return "AdminLeaveRequestResponse[id=" + id + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminLeaveRequestPageResponse(List<AdminLeaveRequestResponse> items, @Nullable String nextCursor) {

		static AdminLeaveRequestPageResponse from(LeaveRequestPage page) {
			return new AdminLeaveRequestPageResponse(page.items().stream().map(AdminLeaveRequestResponse::from).toList(),
					page.nextCursor());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyLeaveRequestResponse(UUID id, LocalDate startsOn, LocalDate endsOn, LeaveRequestStatus status,
			@Nullable String note, Instant requestedAt, @Nullable Instant decidedAt, @Nullable String messageToProvider,
			long lockVersion) {

		static MyLeaveRequestResponse from(LeaveRequestView request) {
			return new MyLeaveRequestResponse(request.id(), request.startsOn(), request.endsOn(), request.status(),
					request.note(), request.requestedAt(), request.decidedAt(), request.messageToProvider(),
					request.lockVersion());
		}

		@Override
		public String toString() {
			return "MyLeaveRequestResponse[id=" + id + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyLeaveRequestPageResponse(List<MyLeaveRequestResponse> items, @Nullable String nextCursor) {

		static MyLeaveRequestPageResponse from(LeaveRequestPage page) {
			return new MyLeaveRequestPageResponse(page.items().stream().map(MyLeaveRequestResponse::from).toList(),
					page.nextCursor());
		}

	}

	// The provider's own record and documents

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyProviderSkillResponse(String code, String categoryCode, @Nullable String certificationLevel) {
	}

	record MyApplicationStageResponse(PipelineStage stage, boolean completed) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyApplicationProgressResponse(@Nullable PipelineStage currentStage, List<MyApplicationStageResponse> stages) {
	}

	/** provider.yaml MyProviderProfile. {@code photo} stays absent until photos are implemented (P0.16 follow-up). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyProviderProfileResponse(UUID id, String reference, ProviderStatus status,
			ApplicationChannel applicationChannel, String fullName, String firstName, String phoneNumber,
			List<String> languages, @Nullable Integer yearsOfExperience, @Nullable ProviderPhotoResponse photo,
			List<String> appliedCategoryCodes, List<UUID> preferredZoneIds, List<UUID> coverageZoneIds,
			@Nullable UUID homeZoneId, List<MyProviderSkillResponse> skills, List<String> activeCategoryCodes,
			@Nullable MyApplicationProgressResponse application, List<ProviderCheckStatusResponse> checks,
			Instant createdAt, long lockVersion) {

		static MyProviderProfileResponse from(OwnProfileView own) {
			ProviderView provider = own.provider();
			MyApplicationProgressResponse application = (own.application() == null) ? null
					: new MyApplicationProgressResponse(provider.currentStage(), own.application()
						.stream()
						.map(stage -> new MyApplicationStageResponse(stage.stage(), stage.completed()))
						.toList());
			return new MyProviderProfileResponse(provider.id(), provider.reference(), provider.status(),
					provider.applicationChannel(), provider.fullName(), provider.firstName(), provider.phoneNumber(),
					provider.languages(), provider.yearsOfExperience(), null, provider.appliedCategoryCodes(),
					provider.preferredZoneIds(), provider.coverageZoneIds(), provider.homeZoneId(),
					provider.skills()
						.stream()
						.map(skill -> new MyProviderSkillResponse(skill.code(), skill.categoryCode(),
								skill.certificationLevel()))
						.toList(),
					provider.categoryActivations()
						.stream()
						.filter(activation -> activation.active())
						.map(activation -> activation.categoryCode())
						.toList(),
					application, provider.checks().stream().map(ProviderCheckStatusResponse::from).toList(),
					provider.createdAt(), provider.lockVersion());
		}

		@Override
		public String toString() {
			return "MyProviderProfileResponse[id=" + id + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyProviderDocumentResponse(UUID id, ProviderDocumentKind kind, @Nullable String idTypeCode,
			@Nullable LocalDate issuedOn, @Nullable LocalDate expiresOn, ProviderDocumentStatus status,
			List<DocumentFileResponse> files, Instant createdAt, @Nullable Instant submittedAt,
			@Nullable Instant reviewedAt, @Nullable String messageToProvider, long lockVersion) {

		static MyProviderDocumentResponse from(ProviderDocumentView document) {
			return new MyProviderDocumentResponse(document.id(), document.kind(), document.idTypeCode(),
					document.issuedOn(), document.expiresOn(), document.status(),
					document.files().stream().map(DocumentFileResponse::from).toList(), document.createdAt(),
					document.submittedAt(), document.reviewedAt(),
					(document.status() == ProviderDocumentStatus.REJECTED) ? document.messageToProvider() : null,
					document.lockVersion());
		}

		@Override
		public String toString() {
			return "MyProviderDocumentResponse[id=" + id + "]";
		}

	}

	record MyProviderDocumentListResponse(List<MyProviderDocumentResponse> items) {

		static MyProviderDocumentListResponse from(ProviderDocumentList list) {
			return new MyProviderDocumentListResponse(
					list.items().stream().map(MyProviderDocumentResponse::from).toList());
		}

	}

}
