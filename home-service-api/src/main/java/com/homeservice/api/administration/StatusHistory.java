package com.homeservice.api.administration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * The status history of every record (Design §8.5, §15.5): one append-only row per status
 * transition, stored separately from the record's current-status field, and read back as a
 * timeline per record.
 * <p>
 * <b>Writing.</b> Call {@link #recordTransition} in the same transaction that stores the record's
 * new status, so a status change and its history row are committed or rolled back together. The
 * methods that write require an active transaction and fail without one. Entries are never
 * updated or deleted; the database rejects both.
 * <p>
 * <b>Consistency.</b> A record's history is a chain: a transition must start from the status
 * of the record's last recorded entry. Recording the same transition twice, or skipping one, is
 * refused with an {@link IllegalStateException}, so every transition has exactly one row.
 */
public interface StatusHistory {

	/**
	 * Appends one transition to the history.
	 * @return the recorded entry, with its correlation ID taken from the logging MDC
	 * @throws IllegalStateException if the record's last recorded status differs from
	 * {@code change.previousStatus()}
	 * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction
	 * is active
	 */
	StatusHistoryEntry recordTransition(StatusChange change);

	/**
	 * Appends the transition described by the engine's result: see {@link StatusChange#of}.
	 */
	default StatusHistoryEntry recordTransition(String recordType, UUID recordId, UUID marketId,
			TransitionResult<?, ?> result, String source, @Nullable String reason, Instant occurredAt) {
		return recordTransition(StatusChange.of(recordType, recordId, marketId, result, source, reason, occurredAt));
	}

	/**
	 * The record's transitions in the order they were recorded, scoped to its market.
	 */
	List<StatusHistoryEntry> timeline(UUID marketId, String recordType, UUID recordId);

}
