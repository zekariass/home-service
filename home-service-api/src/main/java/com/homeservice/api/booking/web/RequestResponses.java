package com.homeservice.api.booking.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.booking.AnswersView;
import com.homeservice.api.booking.ClarificationView;
import com.homeservice.api.booking.RequestSource;
import com.homeservice.api.booking.RequestStatus;
import com.homeservice.api.booking.RequestView;
import com.homeservice.api.booking.SlaKind;
import com.homeservice.api.catalogue.ServiceModel;

import tools.jackson.databind.node.ObjectNode;

/** Request responses of the booking API (contract booking.yaml). */
final class RequestResponses {

	private RequestResponses() {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerAnsweredForm(int formVersion, UUID formVersionId, ObjectNode answers) {

		static CustomerAnsweredForm from(AnswersView form) {
			return new CustomerAnsweredForm(form.formVersion(), form.formVersionId(), form.answers());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminAnsweredForm(int formVersion, UUID formVersionId, ObjectNode answers,
			@Nullable List<String> withheldQuestions) {

		static AdminAnsweredForm from(AnswersView form) {
			return new AdminAnsweredForm(form.formVersion(), form.formVersionId(), form.answers(),
					form.withheldQuestions().isEmpty() ? null : form.withheldQuestions());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ServiceAddress(Map<String, String> values, @Nullable UUID zoneId) {

		static @Nullable ServiceAddress from(RequestView request) {
			return (request.serviceAddress() != null) ? new ServiceAddress(request.serviceAddress(), request.zoneId())
					: null;
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Clarification(String message, Instant requestedAt, @Nullable String response,
			@Nullable Instant respondedAt) {

		static @Nullable Clarification from(@Nullable ClarificationView clarification) {
			return (clarification != null) ? new Clarification(clarification.message(), clarification.requestedAt(),
					clarification.response(), clarification.respondedAt()) : null;
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerRequest(UUID id, String reference, RequestStatus status, String serviceCode,
			@Nullable String variantCode, @Nullable ServiceModel model, @Nullable CustomerAnsweredForm form,
			@Nullable ServiceAddress serviceAddress, @Nullable ScheduleBody preferredSchedule,
			RecipientBodies.@Nullable CustomerView recipient, @Nullable String customerNotes, RequestSource source,
			@Nullable Clarification clarification, @Nullable Instant offerExpectedBy, @Nullable UUID currentOfferId,
			Instant createdAt, @Nullable Instant submittedAt, Instant updatedAt, long lockVersion) {

		static CustomerRequest from(RequestView request) {
			return new CustomerRequest(request.id(), request.reference(), request.status(), request.serviceCode(),
					request.variantCode(), request.model(),
					(request.form() != null) ? CustomerAnsweredForm.from(request.form()) : null,
					ServiceAddress.from(request),
					(request.preferredSchedule() != null) ? ScheduleBody.from(request.preferredSchedule()) : null,
					(request.recipient() != null) ? RecipientBodies.CustomerView.from(request.recipient()) : null,
					request.customerNotes(), request.source(), Clarification.from(request.clarification()),
					request.offerExpectedBy(), request.offerSent() ? request.offerId() : null, request.createdAt(),
					request.submittedAt(), request.updatedAt(), request.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminRequest(UUID id, String reference, RequestStatus status, String serviceCode,
			@Nullable String variantCode, @Nullable ServiceModel model, @Nullable AdminAnsweredForm form,
			@Nullable ServiceAddress serviceAddress, @Nullable ScheduleBody preferredSchedule,
			RecipientBodies.@Nullable AdminView recipient, @Nullable String customerNotes, RequestSource source,
			UUID customerId, @Nullable UUID createdByStaffId, @Nullable Clarification clarification,
			@Nullable Instant offerExpectedBy, @Nullable SlaKind slaKind, @Nullable Instant slaDueAt,
			@Nullable UUID currentOfferId, Instant createdAt, @Nullable Instant submittedAt, Instant updatedAt,
			long lockVersion) {

		static AdminRequest from(RequestView request) {
			return new AdminRequest(request.id(), request.reference(), request.status(), request.serviceCode(),
					request.variantCode(), request.model(),
					(request.form() != null) ? AdminAnsweredForm.from(request.form()) : null,
					ServiceAddress.from(request),
					(request.preferredSchedule() != null) ? ScheduleBody.from(request.preferredSchedule()) : null,
					(request.recipient() != null) ? RecipientBodies.AdminView.from(request.recipient()) : null,
					request.customerNotes(), request.source(), request.customerId(), request.createdByStaffId(),
					Clarification.from(request.clarification()), request.offerExpectedBy(), request.slaKind(),
					request.slaDueAt(), request.offerId(), request.createdAt(), request.submittedAt(),
					request.updatedAt(), request.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerRequestSummary(UUID id, String reference, RequestStatus status, String serviceCode,
			@Nullable ServiceModel model, RequestSource source, Instant createdAt, @Nullable Instant submittedAt,
			@Nullable Instant offerExpectedBy, @Nullable UUID currentOfferId) {

		static CustomerRequestSummary from(RequestView request) {
			return new CustomerRequestSummary(request.id(), request.reference(), request.status(),
					request.serviceCode(), request.model(), request.source(), request.createdAt(),
					request.submittedAt(), request.offerExpectedBy(), request.offerSent() ? request.offerId() : null);
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminRequestSummary(UUID id, String reference, RequestStatus status, String serviceCode,
			@Nullable ServiceModel model, RequestSource source, UUID customerId, Instant createdAt,
			@Nullable Instant submittedAt, @Nullable Instant offerExpectedBy, @Nullable SlaKind slaKind,
			@Nullable Instant slaDueAt, @Nullable UUID currentOfferId) {

		static AdminRequestSummary from(RequestView request) {
			return new AdminRequestSummary(request.id(), request.reference(), request.status(),
					request.serviceCode(), request.model(), request.source(), request.customerId(),
					request.createdAt(), request.submittedAt(), request.offerExpectedBy(), request.slaKind(),
					request.slaDueAt(), request.offerId());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerRequestPage(List<CustomerRequestSummary> items, @Nullable String nextCursor) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminRequestPage(List<AdminRequestSummary> items, @Nullable String nextCursor) {

	}

}
