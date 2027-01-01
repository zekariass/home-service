package com.homeservice.api.assignment.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.assignment.AssignmentEndReason;
import com.homeservice.api.assignment.AssignmentMode;
import com.homeservice.api.assignment.AssignmentRole;
import com.homeservice.api.assignment.AssignmentStatus;
import com.homeservice.api.assignment.AssignmentView;
import com.homeservice.api.assignment.AssignmentWithheldSection;
import com.homeservice.api.assignment.CandidateFlagCode;
import com.homeservice.api.assignment.JobDeclineReasonCode;
import com.homeservice.api.assignment.OverrideReasonCode;
import com.homeservice.api.assignment.ProviderHoldOwnerType;
import com.homeservice.api.assignment.ProviderHoldStatus;
import com.homeservice.api.assignment.ProviderHoldView;
import com.homeservice.api.assignment.RecordedResponse;
import com.homeservice.api.assignment.ResponseChannel;
import com.homeservice.api.assignment.StaffEndReasonCode;
import com.homeservice.api.assignment.StaffingAttention;
import com.homeservice.api.assignment.StaffingSlotStatus;
import com.homeservice.api.assignment.StaffingView;
import com.homeservice.api.identity.ApprovalStatus;
import com.homeservice.api.markets.GeoPoint;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The response bodies of the assignment and staffing operations (assignment.yaml AdminAssignment,
 * AdminOccurrenceStaffing). Sections the caller lacks the permission for are left out and listed
 * in {@code withheld}.
 */
final class AssignmentResponses {

	private AssignmentResponses() {
	}

	private static MoneyAmount amount(Money money, CurrencyDefinitions currencies) {
		return MoneyAmount.of(money, currencies.require(money.currency()));
	}

	private static @Nullable List<AssignmentWithheldSection> withheldNames(List<AssignmentWithheldSection> sections) {
		return sections.isEmpty() ? null : List.copyOf(sections);
	}

	/** Contract schema {@code AssignmentActorType}. */
	enum HistoryActorType {
		STAFF, PROVIDER, SYSTEM
	}

	/** Contract schema {@code JobPayLineType}. */
	enum PayLineType {
		HOURLY_RATE, SHIFT_RATE, PER_JOB, HOLIDAY_MULTIPLIER, ALLOWANCE
	}

	/** The contract's {@code JobPay.basis}. */
	enum PayBasis {
		SCHEDULED_TIME
	}

	/** Contract schema {@code JobWithdrawalReasonCode} (provider withdrawal comes with P1.C1b-2). */
	enum WithdrawalReasonCode {
		UNABLE_TO_ATTEND, TRANSPORT, EMERGENCY, SAFETY_CONCERN, OTHER
	}

	/** The contract's {@code AdminHoldConversion.outcome}. */
	enum HoldConversionOutcome {
		CONVERTED, FAILED
	}

	/** Contract schema {@code HoldConversionFailureReason}. */
	enum HoldConversionFailureReason {
		HOLD_NOT_ACTIVE, TIME_CHANGED, SLOT_NOT_OPEN, PROVIDER_NOT_ASSIGNABLE, OVERRIDE_REQUIRED, PAY_NOT_AVAILABLE,
		TOO_LATE_TO_OFFER
	}

	/** Contract schema {@code AutomaticRunStatus}. */
	enum AutomaticRunStatus {
		RUNNING, PAUSED, COMPLETED, HANDED_OVER, TAKEN_OVER, CANCELLED
	}

	/** Contract schema {@code AutomaticRunEndReason}. */
	enum AutomaticRunEndReason {
		ALL_SLOTS_FILLED, CANDIDATE_LIMIT_REACHED, HAND_OVER_TIME_REACHED, NO_RECOMMENDED_CANDIDATE, MODE_NOT_AUTOMATIC,
		MANUAL_ENHANCED_TIER, TAKEN_OVER_BY_STAFF, OCCURRENCE_ENDED, OCCURRENCE_RETIMED, AGREEMENT_NOT_ACTIVE
	}

	/** Contract schema {@code AdminAssignment}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AssignmentResponse(UUID id, UUID occurrenceId, UUID slotId, AssignmentRole role, UUID providerId,
			String providerReference, String displayName, AssignmentStatus status, AssignmentMode mode,
			@Nullable UUID createdBy, Instant createdAt, @Nullable Instant offeredAt,
			@Nullable Instant responseWindowOpensAt, @Nullable Instant respondBy, @Nullable Boolean smsRequested,
			@Nullable HoldResponse hold, @Nullable ProviderResponse response, @Nullable PayResponse pay,
			@Nullable OverrideResponse override, @Nullable UUID replacesAssignmentId,
			@Nullable UUID replacedByAssignmentId, @Nullable UUID automaticRunId, @Nullable EndResponse ended,
			@Nullable String note, List<HistoryResponse> history, @Nullable List<AssignmentWithheldSection> withheld,
			long lockVersion) {

		static AssignmentResponse from(AssignmentView view, boolean viewPay, CurrencyDefinitions currencies) {
			AssignmentView.Response answer = view.response();
			AssignmentView.Override override = view.override();
			AssignmentView.End ended = view.ended();
			return new AssignmentResponse(view.id(), view.occurrenceId(), view.slotId(), view.role(), view.providerId(),
					view.providerReference(), view.displayName(), view.status(), view.mode(), view.createdBy(),
					view.createdAt(), view.offeredAt(), view.windowOpensAt(), view.respondBy(), view.smsRequested(),
					(view.hold() != null) ? HoldResponse.from(view.hold()) : null,
					(answer != null) ? new ProviderResponse(answer.response(), answer.channel(), answer.respondedAt(),
							answer.recordedAt(), answer.deviceRecordedAt(), answer.recordedBy(),
							answer.declineReasonCode()) : null,
					viewPay ? PayResponse.from(view.pay(), currencies) : null,
					(override != null) ? new OverrideResponse(override.reasonCode(), override.flags(),
							override.recommended(), override.rank(), override.note(), override.requestedBy(),
							override.requestedAt(), null) : null,
					view.replacesAssignmentId(), view.replacedByAssignmentId(), null,
					(ended != null) ? new EndResponse(ended.at(), ended.reason(), ended.staffReasonCode(),
							(ended.withdrawalReasonCode() != null)
									? WithdrawalReasonCode.valueOf(ended.withdrawalReasonCode()) : null,
							ended.endedBy()) : null,
					view.note(), view.history().stream().map(HistoryResponse::from).toList(),
					withheldNames(viewPay ? List.of() : List.of(AssignmentWithheldSection.PAY)), view.lockVersion());
		}

	}

	/** Contract schema {@code AdminProviderHold}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record HoldResponse(UUID holdId, ProviderHoldStatus status, ProviderHoldOwnerType ownerType, UUID ownerId,
			@Nullable Integer offerVersion,
			UUID providerId, Instant startsAt, Instant endsAt, Instant blockedUntil, Instant expiresAt,
			@Nullable Instant endedAt) {

		static HoldResponse from(ProviderHoldView hold) {
			return new HoldResponse(hold.id(), hold.status(), hold.ownerType(), hold.ownerId(),
					hold.offerVersion(), hold.providerId(), hold.startsAt(), hold.endsAt(), hold.blockedUntil(),
					hold.expiresAt(), hold.endedAt());
		}

	}

	/** Contract schema {@code AdminProviderResponse}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ProviderResponse(RecordedResponse response, ResponseChannel channel, Instant respondedAt, Instant recordedAt,
			@Nullable Instant deviceRecordedAt, @Nullable UUID recordedBy,
			@Nullable JobDeclineReasonCode declineReasonCode) {

	}

	/** Contract schema {@code AdminJobPay}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayResponse(MoneyAmount total, List<PayLineResponse> lines, PayBasis basis, boolean publicHoliday,
			PayBookVersionResponse payBookVersion, Instant evaluatedAt) {

		static PayResponse from(AssignmentView.Pay pay, CurrencyDefinitions currencies) {
			return new PayResponse(amount(pay.total(), currencies),
					pay.lines()
						.stream()
						.map(line -> new PayLineResponse(PayLineType.valueOf(line.type()), amount(line.amount(), currencies),
								line.paidMinutes()))
						.toList(),
					PayBasis.SCHEDULED_TIME, pay.publicHoliday(), new PayBookVersionResponse(pay.payBookRef(), pay.payBookHash()),
					pay.evaluatedAt());
		}

	}

	/** Contract schema {@code JobPayLine}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayLineResponse(PayLineType type, MoneyAmount amount, @Nullable Integer paidMinutes) {

	}

	/** Contract schema {@code AssignmentPayBookVersion}. */
	record PayBookVersionResponse(String ref, String contentHash) {

	}

	/** Contract schema {@code AdminAssignmentOverride} (the approval comes with P1.C1b-2). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record OverrideResponse(OverrideReasonCode reasonCode, List<CandidateFlagCode> flags, boolean recommended,
			@Nullable Integer rank, @Nullable String note, UUID requestedBy, Instant requestedAt,
			@Nullable OverrideApprovalResponse approval) {

	}

	/** Contract schema {@code AdminOverrideApproval} (P1.C1b-2). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record OverrideApprovalResponse(UUID approvalId, ApprovalStatus status, @Nullable UUID checkerId,
			@Nullable Instant decidedAt) {

	}

	/** Contract schema {@code AdminAssignmentEnd}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record EndResponse(Instant at, AssignmentEndReason reason, @Nullable StaffEndReasonCode staffReasonCode,
			@Nullable WithdrawalReasonCode withdrawalReasonCode, @Nullable UUID endedBy) {

	}

	/** Contract schema {@code AdminAssignmentHistoryEntry}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record HistoryResponse(@Nullable AssignmentStatus from, AssignmentStatus to, Instant at,
			HistoryActorType actorType, @Nullable UUID actorId, String source, @Nullable String reasonCode) {

		static HistoryResponse from(AssignmentView.HistoryEntry entry) {
			HistoryActorType type = switch (entry.actorType()) {
				case STAFF -> HistoryActorType.STAFF;
				case PROVIDER -> HistoryActorType.PROVIDER;
				default -> HistoryActorType.SYSTEM;
			};
			return new HistoryResponse(entry.from(), entry.to(), entry.at(), type,
					(entry.actorType() == ActorType.SYSTEM) ? null : uuid(entry.actorId()), entry.source(),
					entry.reasonCode());
		}

		private static @Nullable UUID uuid(@Nullable String id) {
			if (id == null) {
				return null;
			}
			try {
				return UUID.fromString(id);
			}
			catch (IllegalArgumentException ex) {
				return null;
			}
		}

	}

	/** Contract schema {@code AdminOccurrenceStaffing}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record StaffingResponse(UUID occurrenceId, UUID agreementId, String agreementReference, AgreementKind agreementKind,
			AgreementStatus agreementStatus, @Nullable UUID requestId, String serviceCode, String variantCode,
			String riskTierCode, OccurrenceStatus occurrenceStatus, Instant startsAt, Instant endsAt, String timeZone,
			@Nullable UUID serviceZoneId, @Nullable PinResponse serviceLocation, List<SlotResponse> slots,
			@Nullable Instant escalationDueAt, boolean escalated, @Nullable Instant escalatedAt,
			@Nullable HoldConversionResponse holdConversion, @Nullable AutomaticRunResponse automaticRun,
			@Nullable List<AssignmentWithheldSection> withheld, long lockVersion) {

		static StaffingResponse from(StaffingView view, boolean viewLocation) {
			GeoPoint pin = view.serviceLocation();
			// The escalation timer, the booking hold's conversion and automatic runs come later (P1.C3).
			return new StaffingResponse(view.occurrenceId(), view.agreementId(), view.agreementReference(),
					view.agreementKind(), view.agreementStatus(), null, view.serviceCode(), view.variantCode(),
					view.riskTierCode(), view.occurrenceStatus(), view.startsAt(), view.endsAt(),
					view.timeZone().getId(), view.serviceZoneId(),
					(viewLocation && pin != null) ? new PinResponse(pin.latitude(), pin.longitude()) : null,
					view.slots().stream().map(SlotResponse::from).toList(), null, view.escalated(), view.escalatedAt(),
					null, null,
					withheldNames(viewLocation ? List.of() : List.of(AssignmentWithheldSection.SERVICE_LOCATION)),
					view.lockVersion());
		}

	}

	/** Contract schema {@code AdminHoldConversion} (P1.C1b-2). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record HoldConversionResponse(UUID holdId, UUID providerId, HoldConversionOutcome outcome,
			@Nullable HoldConversionFailureReason failureReason, @Nullable UUID assignmentId, Instant at) {

	}

	/** Contract schema {@code AdminAutomaticRunSummary} (P1.C3). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AutomaticRunResponse(UUID runId, AutomaticRunStatus status, @Nullable AutomaticRunEndReason endReason,
			@Nullable UUID currentSlotId, @Nullable AssignmentRole currentRole, int candidatesTried, int candidateLimit,
			@Nullable Instant openOfferRespondBy, Instant handOverAt, Instant startedAt, @Nullable Instant endedAt,
			long lockVersion) {

	}

	/** Contract schema {@code ServiceLocationPoint}. */
	record PinResponse(double latitude, double longitude) {

	}

	/** Contract schema {@code AdminStaffingSlot}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record SlotResponse(UUID slotId, AssignmentRole role, @Nullable String skillCode, StaffingSlotStatus status,
			@Nullable SummaryResponse current, @Nullable SummaryResponse pending, List<SummaryResponse> past,
			List<StaffingAttention> attention) {

		static SlotResponse from(StaffingView.Slot slot) {
			return new SlotResponse(slot.slotId(), slot.role(), slot.skillCode(), slot.status(),
					(slot.current() != null) ? SummaryResponse.from(slot.current()) : null,
					(slot.pending() != null) ? SummaryResponse.from(slot.pending()) : null,
					slot.past().stream().map(SummaryResponse::from).toList(),
					slot.attention());
		}

	}

	/** Contract schema {@code AdminAssignmentSummary}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record SummaryResponse(UUID assignmentId, UUID providerId, String providerReference, String displayName,
			AssignmentStatus status, boolean override, Instant createdAt, @Nullable Instant respondBy,
			@Nullable Instant acceptedAt, @Nullable Instant endedAt, @Nullable AssignmentEndReason endReason,
			@Nullable UUID replacesAssignmentId, @Nullable UUID automaticRunId, long lockVersion) {

		static SummaryResponse from(StaffingView.Summary summary) {
			return new SummaryResponse(summary.assignmentId(), summary.providerId(), summary.providerReference(),
					summary.displayName(), summary.status(), summary.override(), summary.createdAt(),
					summary.respondBy(), summary.acceptedAt(), summary.endedAt(), summary.endReason(),
					summary.replacesAssignmentId(), null, summary.lockVersion());
		}

	}

}
