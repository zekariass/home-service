package com.homeservice.api.administration;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * One status transition of a record, to be written to the {@link StatusHistory}. Usually built
 * from the engine's {@link TransitionResult} with {@link #of}.
 *
 * @param recordType the kind of record, lower case with dots, for example {@code booking.request}
 * @param recordId the record's ID
 * @param marketId the market the record belongs to
 * @param previousStatus the status before the transition; {@code null} only for the first
 * status of a new record
 * @param newStatus the status after the transition
 * @param event the event that caused it
 * @param actor who caused it
 * @param source the source or channel, lower-case kebab case, for example {@code admin-console},
 * {@code customer-app} or {@code gateway-webhook}
 * @param reason why, if the actor gave a reason (shown in Admin, so never secrets)
 * @param occurredAt when the transition happened, from the injected {@code Clock} or the
 * verified external event
 */
public record StatusChange(String recordType, UUID recordId, UUID marketId, @Nullable String previousStatus,
		String newStatus, String event, Actor actor, String source, @Nullable String reason, Instant occurredAt) {

	public StatusChange {
		Names.dotted(recordType, "recordType", "booking.request");
		Objects.requireNonNull(recordId, "recordId");
		Objects.requireNonNull(marketId, "marketId");
		if (previousStatus != null) {
			Names.notBlank(previousStatus, "previousStatus");
		}
		Names.notBlank(newStatus, "newStatus");
		Names.notBlank(event, "event");
		Objects.requireNonNull(actor, "actor");
		Names.kebab(source, "source", "admin-console");
		Objects.requireNonNull(occurredAt, "occurredAt");
	}

	/**
	 * The initial status of a new record: the first entry of its history, with no previous
	 * status. Record it in the transaction that creates the record.
	 */
	public static StatusChange created(String recordType, UUID recordId, UUID marketId, Enum<?> initialStatus,
			String event, Actor actor, String source, @Nullable String reason, Instant occurredAt) {
		return new StatusChange(recordType, recordId, marketId, null, initialStatus.name(), event, actor, source, reason,
				occurredAt);
	}

	/**
	 * The change described by a successful transition: its from state, to state, event and actor.
	 */
	public static StatusChange of(String recordType, UUID recordId, UUID marketId, TransitionResult<?, ?> result,
			String source, @Nullable String reason, Instant occurredAt) {
		return new StatusChange(recordType, recordId, marketId, result.from().name(), result.to().name(),
				result.event().name(), result.actor(), source, reason, occurredAt);
	}

}
