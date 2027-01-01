package com.homeservice.api.communications;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A logged contact (communications.yaml Contact). Its summary is absent once erased. Its
 * {@link #toString} hides the summary.
 *
 * @param participantType null for a NOTE
 * @param participantId the customer's or provider's ID; null for OTHER and for a NOTE
 * @param followUpTaskId the task created with it, if one was
 */
public record ContactView(UUID id, RecordRef record, ContactChannel channel, @Nullable ContactDirection direction,
		@Nullable ContactParticipantType participantType, @Nullable UUID participantId,
		@Nullable ContactOutcome outcome, Instant occurredAt, Instant recordedAt, UUID recordedBy,
		@Nullable String summary, @Nullable UUID statusHistoryEntryId, @Nullable UUID followUpTaskId) {

	@Override
	public String toString() {
		return "ContactView[id=" + this.id + ", record=" + this.record + ", channel=" + this.channel + ", <hidden>]";
	}

}
