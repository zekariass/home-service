package com.homeservice.api.communications;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.ActorType;

/**
 * One event on a record's timeline (communications.yaml TimelineItem): codes, times and actor types
 * only, never free text, names, contact details or amounts. Status items carry the status history's
 * event, statuses, source and reason code (or {@code reasonGiven} for a reason that is not a code);
 * CONTACT items their channel, direction and outcome.
 *
 * @param id the status history entry's ID, or the contact's
 * @param record the record the event belongs to: the timeline's, or a related one
 * @param staffUserId the staff user, for STAFF only
 */
public record TimelineItemView(UUID id, TimelineItemKind kind, Instant occurredAt, RecordRef record,
		ActorType actorType, @Nullable UUID staffUserId, @Nullable String event, @Nullable String fromStatus,
		@Nullable String toStatus, @Nullable String source, @Nullable String reasonCode, boolean reasonGiven,
		@Nullable ContactChannel channel, @Nullable ContactDirection direction, @Nullable ContactOutcome outcome) {

}
