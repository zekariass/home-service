package com.homeservice.api.communications;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A contact to log (communications.yaml ContactInput). The participant, direction and outcome are
 * required for every channel but NOTE, and not allowed for NOTE; a NOTE needs a summary. Its
 * {@link #toString} hides the free text. {@code occurredAt} is kept to the microsecond, as it is stored.
 *
 * @param participantType null when no participant was given
 * @param participantId the customer's or provider's ID, null for OTHER
 * @param followUp a follow-up task to create in the same transaction, if any
 */
public record NewContact(RecordRef record, ContactChannel channel, @Nullable ContactDirection direction,
		@Nullable ContactParticipantType participantType, @Nullable UUID participantId,
		@Nullable ContactOutcome outcome, Instant occurredAt, @Nullable String summary,
		@Nullable UUID statusHistoryEntryId, @Nullable NewFollowUp followUp) {

	public NewContact {
		Objects.requireNonNull(record, "record");
		Objects.requireNonNull(channel, "channel");
		// Stored as PostgreSQL timestamptz, to the microsecond: a retry is compared with the stored value.
		occurredAt = Objects.requireNonNull(occurredAt, "occurredAt").truncatedTo(ChronoUnit.MICROS);
	}

	@Override
	public String toString() {
		return "NewContact[record=" + this.record + ", channel=" + this.channel + ", <hidden>]";
	}

}
