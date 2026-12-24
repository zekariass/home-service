package com.homeservice.api.administration;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * A recorded status transition, as read back from the {@link StatusHistory}.
 *
 * @param id the entry's ID
 * @param recordType the kind of record
 * @param recordId the record's ID
 * @param marketId the record's market
 * @param sequence the entry's position in the record's history: 1 for its initial status
 * @param previousStatus the status before; {@code null} for the first status of a record
 * @param newStatus the status after
 * @param event the event that caused it
 * @param actor who caused it
 * @param source the source or channel
 * @param reason the reason given, if any
 * @param correlationId the correlation ID of the request or job that recorded it, if any
 * @param occurredAt when the transition happened
 * @param recordedAt when it was recorded
 */
public record StatusHistoryEntry(UUID id, String recordType, UUID recordId, UUID marketId, long sequence,
		@Nullable String previousStatus, String newStatus, String event, Actor actor, String source,
		@Nullable String reason, @Nullable String correlationId, Instant occurredAt, Instant recordedAt) {

}
