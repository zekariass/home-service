package com.homeservice.api.support.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.support.MeetAndGreetView;
import com.homeservice.api.support.SafeguardingClearanceView;
import com.homeservice.api.support.SafeguardingRequirementKind;
import com.homeservice.api.support.SafeguardingRequirementsView;
import com.homeservice.api.support.SensitiveDetailsAccessView;

/** The response bodies of support.yaml's safeguarding operations, mapped by hand from the views. */
final class SafeguardingResponses {

	static final String VETTING_DETAILS = "VETTING_DETAILS";

	static final String SAFEGUARDING_NOTES = "SAFEGUARDING_NOTES";

	private SafeguardingResponses() {
	}

	// Requirements

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record RequirementsResponse(int version, List<RiskTierSetResponse> riskTiers,
			List<ServiceSetResponse> serviceOverrides, @Nullable Integer accessLogRetentionMonths,
			boolean accessLogRetentionIllustrative, List<String> inPersonFirstPlacementCategoryCodes) {

		static RequirementsResponse from(SafeguardingRequirementsView view) {
			return new RequirementsResponse(view.version(),
					view.riskTiers().stream()
						.map(set -> new RiskTierSetResponse(java.util.Objects.requireNonNull(set.riskTierCode()),
								items(set), set.illustrative()))
						.toList(),
					view.serviceOverrides().stream()
						.map(set -> new ServiceSetResponse(java.util.Objects.requireNonNull(set.serviceCode()),
								items(set), set.illustrative()))
						.toList(),
					view.accessLogRetentionMonths(), view.accessLogRetentionIllustrative(),
					view.inPersonFirstPlacementCategoryCodes());
		}

		private static List<RequirementResponse> items(SafeguardingRequirementsView.RequirementSet set) {
			return set.items().stream().map(RequirementResponse::from).toList();
		}

	}

	record RiskTierSetResponse(String riskTierCode, List<RequirementResponse> requirements, boolean illustrative) {
	}

	record ServiceSetResponse(String serviceCode, List<RequirementResponse> requirements, boolean illustrative) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record RequirementResponse(String code, SafeguardingRequirementKind kind, @Nullable String providerStage,
			@Nullable String trainingModuleCode, @Nullable Integer reverifyAfterMonths,
			@Nullable Integer reviewedVisitCount, @Nullable Integer reviewDueHoursAfterVisit, boolean illustrative) {

		static RequirementResponse from(SafeguardingRequirementsView.Item item) {
			return new RequirementResponse(item.code(), item.kind(),
					(item.providerStage() == null) ? null : item.providerStage().name(), item.trainingModuleCode(),
					item.reverifyAfterMonths(), item.reviewedVisitCount(), item.reviewDueHoursAfterVisit(),
					item.illustrative());
		}

	}

	// Clearance

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ClearanceResponse(UUID providerId, String serviceCode, String riskTierCode, @Nullable UUID customerId,
			int requirementsVersion, boolean requirementsConfigured, boolean met, List<ClearanceItemResponse> items,
			Instant checkedAt, @Nullable List<String> withheld) {

		/** Without {@code vetting}, the PROVIDER_CHECK items are left out but still count (provider Q25). */
		static ClearanceResponse from(SafeguardingClearanceView view, boolean vetting) {
			List<ClearanceItemResponse> items = view.items().stream()
				.filter(item -> vetting || item.kind() != SafeguardingRequirementKind.PROVIDER_CHECK)
				.map(item -> new ClearanceItemResponse(item.code(), item.kind().name(), item.status().name(),
						(item.reason() == null) ? null : item.reason().name(), item.validUntil(), item.meetAndGreetId()))
				.toList();
			return new ClearanceResponse(view.providerId(), view.serviceCode(), view.riskTierCode(), view.customerId(),
					view.requirementsVersion(), view.requirementsConfigured(), view.met(), items, view.checkedAt(),
					vetting ? null : List.of(VETTING_DETAILS));
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ClearanceItemResponse(String code, String kind, String status, @Nullable String reason,
			@Nullable LocalDate validUntil, @Nullable UUID meetAndGreetId) {
	}

	// Meet-and-greets

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ContextResponse(@Nullable UUID requestId, @Nullable UUID agreementId) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record StaffActionResponse(UUID staffId, Instant at, @Nullable UUID noteId) {

		static @Nullable StaffActionResponse from(MeetAndGreetView.@Nullable StaffAction action) {
			return (action == null) ? null : new StaffActionResponse(action.staffId(), action.at(), action.noteId());
		}

	}

	record OutcomeResponse(String result, Instant heldAt, String mode, UUID conductedBy, StaffActionResponse recorded) {
	}

	record DecisionResponse(String decision, StaffActionResponse decided) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CancellationResponse(String reasonCode, Instant cancelledAt, @Nullable UUID staffId, @Nullable UUID noteId) {
	}

	record RevocationResponse(String reasonCode, StaffActionResponse revoked) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record StatusChangeResponse(@Nullable String from, String to, String actorType, @Nullable UUID staffId,
			@Nullable String reasonCode, Instant at) {
	}

	record StaffNoteResponse(UUID id, String kind, String text, UUID staffId, Instant writtenAt) {

		@Override
		public String toString() {
			return "StaffNoteResponse[id=" + this.id + ", kind=" + this.kind + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MeetAndGreetResponse(UUID id, String status, UUID providerId, UUID customerId, String serviceCode,
			String categoryCode, ContextResponse context, String mode, Instant scheduledStart, Instant scheduledEnd,
			StaffActionResponse scheduled, @Nullable OutcomeResponse outcome, @Nullable DecisionResponse decision,
			@Nullable CancellationResponse cancellation, @Nullable RevocationResponse revocation,
			List<StatusChangeResponse> history, @Nullable List<StaffNoteResponse> notes,
			@Nullable List<String> withheld, Instant createdAt, Instant updatedAt, long lockVersion) {

		/** With {@code notesWithheld}, SAFEGUARDING_NOTES is listed in {@code withheld} ({@code getAdminMeetAndGreet}). */
		static MeetAndGreetResponse from(MeetAndGreetView view, boolean notesWithheld) {
			MeetAndGreetView.Outcome outcome = view.outcome();
			MeetAndGreetView.Decision decision = view.decision();
			MeetAndGreetView.Cancellation cancellation = view.cancellation();
			MeetAndGreetView.Revocation revocation = view.revocation();
			List<MeetAndGreetView.StaffNote> notes = view.notes();
			return new MeetAndGreetResponse(view.id(), view.status().name(), view.providerId(), view.customerId(),
					view.serviceCode(), view.categoryCode(), new ContextResponse(view.requestId(), view.agreementId()),
					view.mode().name(), view.scheduledStart(), view.scheduledEnd(),
					java.util.Objects.requireNonNull(StaffActionResponse.from(view.scheduled())),
					(outcome == null) ? null
							: new OutcomeResponse(outcome.result().name(), outcome.heldAt(), outcome.mode().name(),
									outcome.conductedBy(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(outcome.recorded()))),
					(decision == null) ? null
							: new DecisionResponse(decision.decision().name(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(decision.decided()))),
					(cancellation == null) ? null
							: new CancellationResponse(cancellation.reasonCode().name(), cancellation.cancelledAt(),
									cancellation.staffId(), cancellation.noteId()),
					(revocation == null) ? null
							: new RevocationResponse(revocation.reasonCode().name(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(revocation.revoked()))),
					view.history().stream()
						.map(change -> new StatusChangeResponse(change.from(), change.to(), change.actorType(),
								change.staffId(), change.reasonCode(), change.at()))
						.toList(),
					(notes == null) ? null
							: notes.stream()
								.map(note -> new StaffNoteResponse(note.id(), note.kind().name(), note.text(),
										note.staffId(), note.writtenAt()))
								.toList(),
					notesWithheld ? List.of(SAFEGUARDING_NOTES) : null, view.createdAt(), view.updatedAt(),
					view.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MeetAndGreetSummaryResponse(UUID id, String status, UUID providerId, UUID customerId, String serviceCode,
			String categoryCode, String mode, Instant scheduledStart, Instant scheduledEnd, @Nullable String result,
			long lockVersion) {

		static MeetAndGreetSummaryResponse from(MeetAndGreetView view) {
			MeetAndGreetView.Outcome outcome = view.outcome();
			return new MeetAndGreetSummaryResponse(view.id(), view.status().name(), view.providerId(),
					view.customerId(), view.serviceCode(), view.categoryCode(), view.mode().name(),
					view.scheduledStart(), view.scheduledEnd(), (outcome == null) ? null : outcome.result().name(),
					view.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MeetAndGreetPageResponse(List<MeetAndGreetSummaryResponse> items, @Nullable String nextCursor) {

		static MeetAndGreetPageResponse from(MeetAndGreetView.Page page) {
			return new MeetAndGreetPageResponse(page.items().stream().map(MeetAndGreetSummaryResponse::from).toList(),
					page.nextCursor());
		}

	}

	// Access log

	record AccessorResponse(String type, UUID id) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record BasisResponse(String kind, @Nullable String permission, @Nullable UUID assignmentId) {
	}

	record AccessEntryResponse(UUID id, Instant occurredAt, AccessorResponse accessor, BasisResponse basis,
			UUID customerId, String recordType, UUID recordId, List<String> sections, String classification,
			String purpose, String operationId, String outcome, String correlationId) {

		static AccessEntryResponse from(SensitiveDetailsAccessView view) {
			return new AccessEntryResponse(view.id(), view.occurredAt(),
					new AccessorResponse(view.accessorType(), view.accessorId()),
					new BasisResponse(view.basisKind(), view.basisPermission(), view.basisAssignmentId()),
					view.customerId(), view.recordType(), view.recordId(), view.sections(), view.classification(),
					view.purpose(), view.operationId(), view.outcome(), view.correlationId());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AccessPageResponse(List<AccessEntryResponse> items, @Nullable String nextCursor) {

		static AccessPageResponse from(SensitiveDetailsAccessView.Page page) {
			return new AccessPageResponse(page.items().stream().map(AccessEntryResponse::from).toList(),
					page.nextCursor());
		}

	}

}
