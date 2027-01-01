package com.homeservice.api.communications.web;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.homeservice.api.communications.ContactChannel;
import com.homeservice.api.communications.ContactDirection;
import com.homeservice.api.communications.ContactOutcome;
import com.homeservice.api.communications.ContactParticipantType;
import com.homeservice.api.communications.NewContact;
import com.homeservice.api.communications.NewFollowUp;
import com.homeservice.api.communications.RecordRef;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The request bodies of communications.yaml's contact log operations. Every body refuses fields the
 * schema does not have (400), and every {@code toString} hides the free text.
 */
final class ContactLogRequests {

	private ContactLogRequests() {
	}

	private static void refuseUnknown() {
		throw new InvalidContactLogRequestException();
	}

	/** Contract schema {@code RecordRef}. */
	record RecordRefInput(@NotNull String recordType, @NotNull UUID recordId) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		RecordRef toRecord() {
			return ContactLogCallers.record(this.recordType, this.recordId);
		}

	}

	/** Contract schema {@code ContactParticipant}. */
	record ParticipantInput(@NotNull ContactParticipantType type, @Nullable UUID id) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

	/** Contract schema {@code ContactFollowUpInput}. */
	record FollowUpInput(@NotNull @Size(min = 1, max = 200) String nextAction, @NotNull Instant dueAt,
			@Nullable UUID ownerId) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		NewFollowUp toFollowUp() {
			return new NewFollowUp(this.nextAction, this.dueAt, this.ownerId);
		}

		@Override
		public String toString() {
			return "FollowUpInput[dueAt=" + this.dueAt + ", <hidden>]";
		}

	}

	/** Contract schema {@code ContactInput}. */
	record ContactInput(@NotNull @Valid RecordRefInput record, @NotNull ContactChannel channel,
			@Nullable ContactDirection direction, @Nullable @Valid ParticipantInput participant,
			@Nullable ContactOutcome outcome, @NotNull Instant occurredAt,
			@Nullable @Size(min = 1, max = 1000) String summary, @Nullable UUID statusHistoryEntryId,
			@Nullable @Valid FollowUpInput followUp) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		NewContact toContact() {
			ParticipantInput who = this.participant;
			FollowUpInput next = this.followUp;
			return new NewContact(this.record.toRecord(), this.channel, this.direction,
					(who != null) ? who.type() : null, (who != null) ? who.id() : null, this.outcome, this.occurredAt,
					this.summary, this.statusHistoryEntryId, (next != null) ? next.toFollowUp() : null);
		}

		@Override
		public String toString() {
			return "ContactInput[record=" + this.record + ", channel=" + this.channel + ", <hidden>]";
		}

	}

	/** Contract schema {@code FollowUpTaskInput}. */
	record FollowUpTaskInput(@NotNull @Valid RecordRefInput record, @NotNull @Size(min = 1, max = 200) String nextAction,
			@NotNull Instant dueAt, @Nullable UUID ownerId) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		NewFollowUp toFollowUp() {
			return new NewFollowUp(this.nextAction, this.dueAt, this.ownerId);
		}

		@Override
		public String toString() {
			return "FollowUpTaskInput[record=" + this.record + ", dueAt=" + this.dueAt + ", <hidden>]";
		}

	}

	/** Contract schema {@code FollowUpTaskCompletionInput}. */
	record FollowUpTaskCompletionInput(@NotNull @Min(0) Long lockVersion, @Nullable @Size(min = 1, max = 500) String note) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

		@Override
		public String toString() {
			return "FollowUpTaskCompletionInput[lockVersion=" + this.lockVersion + ", <hidden>]";
		}

	}

	/** Contract schema {@code FollowUpTaskReassignmentInput}. */
	record FollowUpTaskReassignmentInput(@NotNull @Min(0) Long lockVersion, @NotNull UUID ownerId) {

		@JsonAnySetter
		void unknown(String name, @Nullable Object value) {
			refuseUnknown();
		}

	}

}
