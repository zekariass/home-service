package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * An assignment as staff see it (assignment.yaml AdminAssignment). The pay is the provider's pay
 * line: the web layer leaves it out for a caller without {@code assignment.view-provider-pay}.
 * @param hold the hold of a pending assignment, or the hold an accepted one was converted from;
 * null when it was recorded as accepted directly
 * @param replacedByAssignmentId the latest assignment made to replace this one, if any
 * @param note the staff note, internal
 * @param history the StatusHistory entries, oldest first
 * @param lockVersion the assignment's version
 */
public record AssignmentView(UUID id, UUID occurrenceId, UUID slotId, AssignmentRole role, UUID providerId,
		String providerReference, String displayName, AssignmentStatus status, AssignmentMode mode,
		@Nullable UUID createdBy, Instant createdAt, @Nullable Instant offeredAt, @Nullable Instant windowOpensAt,
		@Nullable Instant respondBy, @Nullable Boolean smsRequested, @Nullable ProviderHoldView hold,
		@Nullable Response response, Pay pay, @Nullable Override override, @Nullable UUID replacesAssignmentId,
		@Nullable UUID replacedByAssignmentId, @Nullable End ended, @Nullable String note, List<HistoryEntry> history,
		long lockVersion) {

	public AssignmentView {
		history = List.copyOf(history);
	}

	/** The provider's answer, how it came and who recorded it (Design §8.1). */
	public record Response(RecordedResponse response, ResponseChannel channel, Instant respondedAt,
			Instant recordedAt, @Nullable UUID recordedBy, @Nullable JobDeclineReasonCode declineReasonCode,
			@Nullable Instant deviceRecordedAt) {

	}

	/** The pay shown, evaluated once when the assignment was created (Q9). */
	public record Pay(Money total, List<PayLine> lines, boolean publicHoliday, String payBookRef, String payBookHash,
			Instant evaluatedAt) {

		public Pay {
			lines = List.copyOf(lines);
		}

	}

	/** One line of the pay shown; {@code type} is the ledger's pay-rule type name. */
	public record PayLine(String type, Money amount, @Nullable Integer paidMinutes) {

	}

	/** An override as recorded, with the flags it covers. */
	public record Override(OverrideReasonCode reasonCode, List<CandidateFlagCode> flags, boolean recommended,
			@Nullable Integer rank, @Nullable String note, UUID requestedBy, Instant requestedAt,
			@Nullable UUID approvalId) {

		public Override {
			flags = List.copyOf(flags);
		}

	}

	/** How the assignment ended. */
	public record End(Instant at, AssignmentEndReason reason, @Nullable StaffEndReasonCode staffReasonCode,
			@Nullable String withdrawalReasonCode, @Nullable UUID endedBy, boolean lateWithdrawal) {

	}

	/** One StatusHistory entry: codes and IDs only. */
	public record HistoryEntry(@Nullable AssignmentStatus from, AssignmentStatus to, Instant at, ActorType actorType,
			@Nullable String actorId, String source, @Nullable String reasonCode) {

	}

}
