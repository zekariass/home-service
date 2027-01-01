package com.homeservice.api.support;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A meet-and-greet as staff see it (support.yaml AdminMeetAndGreet). {@code notes} is null unless
 * the caller asked for them with the permission to read them ({@code getAdminMeetAndGreet}); the
 * IDs of the notes given with each step are always there.
 */
public record MeetAndGreetView(UUID id, MeetAndGreetStatus status, UUID providerId, UUID customerId,
		String serviceCode, String categoryCode, @Nullable UUID requestId, @Nullable UUID agreementId,
		MeetAndGreetMode mode, Instant scheduledStart, Instant scheduledEnd, StaffAction scheduled,
		@Nullable Outcome outcome, @Nullable Decision decision, @Nullable Cancellation cancellation,
		@Nullable Revocation revocation, List<StatusChange> history, @Nullable List<StaffNote> notes,
		Instant createdAt, Instant updatedAt, long lockVersion) {

	/** Who did something and when, and the ID of the note they gave with it. */
	public record StaffAction(UUID staffId, Instant at, @Nullable UUID noteId) {

	}

	public record Outcome(MeetAndGreetResult result, Instant heldAt, MeetAndGreetMode mode, UUID conductedBy,
			StaffAction recorded) {

	}

	public record Decision(SafeguardingDecision decision, StaffAction decided) {

	}

	public record Cancellation(MeetAndGreetCancellationReason reasonCode, Instant cancelledAt, @Nullable UUID staffId,
			@Nullable UUID noteId) {

	}

	public record Revocation(MeetAndGreetRevocationReason reasonCode, StaffAction revoked) {

	}

	/** One StatusHistory row, codes only. {@code staffId} is null for the system. */
	public record StatusChange(@Nullable String from, String to, String actorType, @Nullable UUID staffId,
			@Nullable String reasonCode, Instant at) {

	}

	/** A safeguarding staff note: free text, never logged. */
	public record StaffNote(UUID id, SafeguardingStaffNoteKind kind, String text, UUID staffId, Instant writtenAt) {

		@Override
		public String toString() {
			return "StaffNote[id=" + this.id + ", kind=" + this.kind + "]";
		}

	}

	/** A page of meet-and-greets, with the cursor of the next one when there is more. */
	public record Page(List<MeetAndGreetView> items, @Nullable String nextCursor) {

	}

	/** The schedule input (support.yaml MeetAndGreetScheduleInput); exactly one of the two context IDs. */
	public record Schedule(UUID providerId, @Nullable UUID requestId, @Nullable UUID agreementId, MeetAndGreetMode mode,
			Instant scheduledStart, Instant scheduledEnd, @Nullable String note) {

		@Override
		public String toString() {
			return "Schedule[providerId=" + this.providerId + ", requestId=" + this.requestId + ", agreementId="
					+ this.agreementId + ", mode=" + this.mode + "]";
		}

	}

}
