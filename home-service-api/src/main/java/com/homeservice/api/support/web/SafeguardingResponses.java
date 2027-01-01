package com.homeservice.api.support.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.support.FirstVisitReviewDecision;
import com.homeservice.api.support.FirstVisitReviewMethod;
import com.homeservice.api.support.FirstVisitReviewResult;
import com.homeservice.api.support.FirstVisitReviewStatus;
import com.homeservice.api.support.FirstVisitReviewView;
import com.homeservice.api.support.MeetAndGreetCancellationReason;
import com.homeservice.api.support.MeetAndGreetMode;
import com.homeservice.api.support.MeetAndGreetResult;
import com.homeservice.api.support.MeetAndGreetRevocationReason;
import com.homeservice.api.support.MeetAndGreetStatus;
import com.homeservice.api.support.MeetAndGreetView;
import com.homeservice.api.support.SafeguardingClearanceReason;
import com.homeservice.api.support.SafeguardingDecision;
import com.homeservice.api.support.SafeguardingItemStatus;
import com.homeservice.api.support.SafeguardingQueue;
import com.homeservice.api.support.SafeguardingQueueItemKind;
import com.homeservice.api.support.SafeguardingStaffNoteKind;
import com.homeservice.api.support.SafeguardingClearanceView;
import com.homeservice.api.support.SafeguardingRequirementKind;
import com.homeservice.api.support.SafeguardingRequirementsView;
import com.homeservice.api.support.SensitiveDetailsAccessView;

/** The response bodies of support.yaml's safeguarding operations, mapped by hand from the views. */
final class SafeguardingResponses {

	private SafeguardingResponses() {
	}

	/** A section a response leaves out for the caller (SafeguardingWithheldSection). */
	enum Withheld {

		VETTING_DETAILS, SAFEGUARDING_NOTES

	}

	/** Who made a status change, as staff see it. */
	enum ChangeActorType {

		STAFF, SYSTEM;

		static ChangeActorType of(String actorType) {
			return "STAFF".equals(actorType) ? STAFF : SYSTEM;
		}

	}

	/** The classification of the details an access-log entry is about. */
	enum Classification {

		CHILD_OR_ELDERLY

	}

	// Requirements

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record RequirementsResponse(int version, List<RiskTierSetResponse> riskTiers,
			List<ServiceSetResponse> serviceOverrides, @Nullable Integer accessLogRetentionMonths,
			boolean accessLogRetentionIllustrative, List<String> inPersonFirstPlacementCategoryCodes,
			@Nullable Integer clearanceLapseReminderDays) {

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
					view.inPersonFirstPlacementCategoryCodes(), view.clearanceLapseReminderDays());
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
			@Nullable Integer reviewedVisitCount, @Nullable Integer reviewDueHoursAfterVisit,
			@Nullable Integer reviewOverdueBlockHours, boolean illustrative) {

		static RequirementResponse from(SafeguardingRequirementsView.Item item) {
			return new RequirementResponse(item.code(), item.kind(),
					(item.providerStage() == null) ? null : item.providerStage().name(), item.trainingModuleCode(),
					item.reverifyAfterMonths(), item.reviewedVisitCount(), item.reviewDueHoursAfterVisit(),
					item.reviewOverdueBlockHours(), item.illustrative());
		}

	}

	// Clearance

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ClearanceResponse(UUID providerId, String serviceCode, String riskTierCode, @Nullable UUID customerId,
			int requirementsVersion, boolean requirementsConfigured, boolean met, List<ClearanceItemResponse> items,
			Instant checkedAt, @Nullable List<Withheld> withheld) {

		/** Without {@code vetting}, the PROVIDER_CHECK items are left out but still count (provider Q25). */
		static ClearanceResponse from(SafeguardingClearanceView view, boolean vetting) {
			List<ClearanceItemResponse> items = view.items().stream()
				.filter(item -> vetting || item.kind() != SafeguardingRequirementKind.PROVIDER_CHECK)
				.map(item -> new ClearanceItemResponse(item.code(), item.kind(), item.status(), item.reason(),
						item.validUntil(), item.meetAndGreetId()))
				.toList();
			return new ClearanceResponse(view.providerId(), view.serviceCode(), view.riskTierCode(), view.customerId(),
					view.requirementsVersion(), view.requirementsConfigured(), view.met(), items, view.checkedAt(),
					vetting ? null : List.of(Withheld.VETTING_DETAILS));
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ClearanceItemResponse(String code, SafeguardingRequirementKind kind, SafeguardingItemStatus status,
			@Nullable SafeguardingClearanceReason reason,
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

	record OutcomeResponse(MeetAndGreetResult result, Instant heldAt, MeetAndGreetMode mode, UUID conductedBy,
			StaffActionResponse recorded) {
	}

	record DecisionResponse(SafeguardingDecision decision, StaffActionResponse decided) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CancellationResponse(MeetAndGreetCancellationReason reasonCode, Instant cancelledAt, @Nullable UUID staffId,
			@Nullable UUID noteId) {
	}

	record RevocationResponse(MeetAndGreetRevocationReason reasonCode, StaffActionResponse revoked) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record StatusChangeResponse(@Nullable String from, String to, ChangeActorType actorType, @Nullable UUID staffId,
			@Nullable String reasonCode, Instant at) {
	}

	record StaffNoteResponse(UUID id, SafeguardingStaffNoteKind kind, String text, UUID staffId, Instant writtenAt) {

		@Override
		public String toString() {
			return "StaffNoteResponse[id=" + this.id + ", kind=" + this.kind + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MeetAndGreetResponse(UUID id, MeetAndGreetStatus status, UUID providerId, UUID customerId,
			String serviceCode, String categoryCode, ContextResponse context, MeetAndGreetMode mode,
			Instant scheduledStart, Instant scheduledEnd, StaffActionResponse scheduled,
			@Nullable OutcomeResponse outcome, @Nullable DecisionResponse decision,
			@Nullable CancellationResponse cancellation, @Nullable RevocationResponse revocation,
			@Nullable LocalDate validUntil, List<StatusChangeResponse> history,
			@Nullable List<StaffNoteResponse> notes, @Nullable List<Withheld> withheld, Instant createdAt,
			Instant updatedAt, long lockVersion) {

		/** With {@code notesWithheld}, SAFEGUARDING_NOTES is listed in {@code withheld} ({@code getAdminMeetAndGreet}). */
		static MeetAndGreetResponse from(MeetAndGreetView view, boolean notesWithheld) {
			MeetAndGreetView.Outcome outcome = view.outcome();
			MeetAndGreetView.Decision decision = view.decision();
			MeetAndGreetView.Cancellation cancellation = view.cancellation();
			MeetAndGreetView.Revocation revocation = view.revocation();
			List<MeetAndGreetView.StaffNote> notes = view.notes();
			return new MeetAndGreetResponse(view.id(), view.status(), view.providerId(), view.customerId(),
					view.serviceCode(), view.categoryCode(), new ContextResponse(view.requestId(), view.agreementId()),
					view.mode(), view.scheduledStart(), view.scheduledEnd(),
					java.util.Objects.requireNonNull(StaffActionResponse.from(view.scheduled())),
					(outcome == null) ? null
							: new OutcomeResponse(outcome.result(), outcome.heldAt(), outcome.mode(),
									outcome.conductedBy(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(outcome.recorded()))),
					(decision == null) ? null
							: new DecisionResponse(decision.decision(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(decision.decided()))),
					(cancellation == null) ? null
							: new CancellationResponse(cancellation.reasonCode(), cancellation.cancelledAt(),
									cancellation.staffId(), cancellation.noteId()),
					(revocation == null) ? null
							: new RevocationResponse(revocation.reasonCode(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(revocation.revoked()))),
					// A meet-and-greet does not expire in any market yet (Q3: no reverifyAfterMonths).
					null,
					view.history().stream()
						.map(change -> new StatusChangeResponse(change.from(), change.to(),
								ChangeActorType.of(change.actorType()),
								change.staffId(), change.reasonCode(), change.at()))
						.toList(),
					(notes == null) ? null
							: notes.stream()
								.map(note -> new StaffNoteResponse(note.id(), note.kind(), note.text(),
										note.staffId(), note.writtenAt()))
								.toList(),
					notesWithheld ? List.of(Withheld.SAFEGUARDING_NOTES) : null, view.createdAt(), view.updatedAt(),
					view.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MeetAndGreetSummaryResponse(UUID id, MeetAndGreetStatus status, UUID providerId, UUID customerId,
			String serviceCode, String categoryCode, MeetAndGreetMode mode, Instant scheduledStart,
			Instant scheduledEnd, @Nullable MeetAndGreetResult result, @Nullable LocalDate validUntil,
			long lockVersion) {

		static MeetAndGreetSummaryResponse from(MeetAndGreetView view) {
			MeetAndGreetView.Outcome outcome = view.outcome();
			return new MeetAndGreetSummaryResponse(view.id(), view.status(), view.providerId(), view.customerId(),
					view.serviceCode(), view.categoryCode(), view.mode(), view.scheduledStart(), view.scheduledEnd(),
					(outcome == null) ? null : outcome.result(), null, view.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MeetAndGreetPageResponse(List<MeetAndGreetSummaryResponse> items, @Nullable String nextCursor) {

		static MeetAndGreetPageResponse from(MeetAndGreetView.Page page) {
			return new MeetAndGreetPageResponse(page.items().stream().map(MeetAndGreetSummaryResponse::from).toList(),
					page.nextCursor());
		}

	}

	// First-visit reviews and the queue

	record FindingResponse(FirstVisitReviewMethod method, FirstVisitReviewResult result, Instant performedAt,
			UUID performedBy, StaffActionResponse recorded) {
	}

	record ReviewDecisionResponse(FirstVisitReviewDecision decision, StaffActionResponse decided) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FirstVisitReviewResponse(UUID id, FirstVisitReviewStatus status, UUID occurrenceId, UUID assignmentId,
			UUID providerId, UUID customerId, String serviceCode, String categoryCode, int visitNumber,
			Instant visitStartsAt, Instant visitEndsAt, Instant dueBy, boolean overdue,
			@Nullable FindingResponse finding, @Nullable ReviewDecisionResponse decision,
			List<StatusChangeResponse> history, @Nullable List<StaffNoteResponse> notes,
			@Nullable List<Withheld> withheld, Instant createdAt, Instant updatedAt, long lockVersion) {

		/** With {@code notesWithheld}, SAFEGUARDING_NOTES is listed in {@code withheld} ({@code getAdminFirstVisitReview}). */
		static FirstVisitReviewResponse from(FirstVisitReviewView view, boolean notesWithheld) {
			FirstVisitReviewView.Finding finding = view.finding();
			FirstVisitReviewView.Decision decision = view.decision();
			List<MeetAndGreetView.StaffNote> notes = view.notes();
			return new FirstVisitReviewResponse(view.id(), view.status(), view.occurrenceId(), view.assignmentId(),
					view.providerId(), view.customerId(), view.serviceCode(), view.categoryCode(), view.visitNumber(),
					view.visitStartsAt(), view.visitEndsAt(), view.dueBy(), view.overdue(),
					(finding == null) ? null
							: new FindingResponse(finding.method(), finding.result(), finding.performedAt(),
									finding.performedBy(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(finding.recorded()))),
					(decision == null) ? null
							: new ReviewDecisionResponse(decision.decision(),
									java.util.Objects.requireNonNull(StaffActionResponse.from(decision.decided()))),
					view.history().stream()
						.map(change -> new StatusChangeResponse(change.from(), change.to(),
								ChangeActorType.of(change.actorType()), change.staffId(), change.reasonCode(),
								change.at()))
						.toList(),
					(notes == null) ? null
							: notes.stream()
								.map(note -> new StaffNoteResponse(note.id(), note.kind(), note.text(),
										note.staffId(), note.writtenAt()))
								.toList(),
					notesWithheld ? List.of(Withheld.SAFEGUARDING_NOTES) : null, view.createdAt(), view.updatedAt(),
					view.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FirstVisitReviewSummaryResponse(UUID id, FirstVisitReviewStatus status, UUID occurrenceId,
			UUID assignmentId, UUID providerId, UUID customerId, String serviceCode, String categoryCode,
			int visitNumber, Instant visitStartsAt, Instant visitEndsAt, Instant dueBy, boolean overdue,
			@Nullable FirstVisitReviewResult result, long lockVersion) {

		static FirstVisitReviewSummaryResponse from(FirstVisitReviewView view) {
			FirstVisitReviewView.Finding finding = view.finding();
			return new FirstVisitReviewSummaryResponse(view.id(), view.status(), view.occurrenceId(),
					view.assignmentId(), view.providerId(), view.customerId(), view.serviceCode(), view.categoryCode(),
					view.visitNumber(), view.visitStartsAt(), view.visitEndsAt(), view.dueBy(), view.overdue(),
					(finding == null) ? null : finding.result(), view.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FirstVisitReviewPageResponse(List<FirstVisitReviewSummaryResponse> items, @Nullable String nextCursor) {

		static FirstVisitReviewPageResponse from(FirstVisitReviewView.Page page) {
			return new FirstVisitReviewPageResponse(
					page.items().stream().map(FirstVisitReviewSummaryResponse::from).toList(), page.nextCursor());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record QueueItemResponse(SafeguardingQueueItemKind kind, UUID recordId, UUID providerId, UUID customerId,
			String serviceCode, String categoryCode, @Nullable UUID occurrenceId, Instant dueAt, boolean overdue,
			@Nullable FirstVisitReviewResult result, long lockVersion) {

		static QueueItemResponse from(SafeguardingQueue.Item item) {
			return new QueueItemResponse(item.kind(), item.recordId(), item.providerId(), item.customerId(),
					item.serviceCode(), item.categoryCode(), item.occurrenceId(), item.dueAt(), item.overdue(),
					item.result(), item.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record QueuePageResponse(List<QueueItemResponse> items, @Nullable String nextCursor) {

		static QueuePageResponse from(SafeguardingQueue.Page page) {
			return new QueuePageResponse(page.items().stream().map(QueueItemResponse::from).toList(),
					page.nextCursor());
		}

	}

	// Access log

	record AccessorResponse(SensitiveDetailsAccess.AccessorType type, UUID id) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record BasisResponse(SensitiveDetailsAccess.BasisKind kind, @Nullable String permission,
			@Nullable UUID assignmentId) {
	}

	record AccessEntryResponse(UUID id, Instant occurredAt, AccessorResponse accessor, BasisResponse basis,
			UUID customerId, String recordType, UUID recordId, List<String> sections, Classification classification,
			String purpose, String operationId, SensitiveDetailsAccess.Outcome outcome, String correlationId) {

		static AccessEntryResponse from(SensitiveDetailsAccessView view) {
			return new AccessEntryResponse(view.id(), view.occurredAt(),
					new AccessorResponse(SensitiveDetailsAccess.AccessorType.valueOf(view.accessorType()), view.accessorId()),
					new BasisResponse(SensitiveDetailsAccess.BasisKind.valueOf(view.basisKind()), view.basisPermission(),
							view.basisAssignmentId()),
					view.customerId(), view.recordType(), view.recordId(), view.sections(),
					Classification.valueOf(view.classification()), view.purpose(), view.operationId(),
					SensitiveDetailsAccess.Outcome.valueOf(view.outcome()), view.correlationId());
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
