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
 * <b>Consistency.</b> A record's history is a numbered chain. Its first entry is the record's
 * initial status, with no previous status ({@link StatusChange#created}); every later transition
 * must start from the status of the last entry. Recording a transition twice, skipping one, or
 * recording two concurrent transitions from the same status is refused with a
 * {@link StatusHistoryConflictException} (a unique per-record sequence number catches the
 * concurrent case), so every transition has exactly one row. A transition of a record without
 * history is refused with an {@code IllegalStateException} instead: its created entry is missing,
 * which is the caller's bug, not a conflict.
 * <p>
 * <b>Market scope.</b> Like every published service, this works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one: the market passed
 * must be the current market, entered before the transaction starts.
 * <p>
 * This protects the history, not the record: the calling module must still version (optimistic
 * locking) or lock its record, so that two concurrent transitions cannot both change its status.
 */
public interface StatusHistory {

	/**
	 * Appends one transition to the history.
	 * @return the recorded entry, with its correlation ID taken from the logging MDC
	 * @throws StatusHistoryConflictException if the change does not continue the record's
	 * history: a previous status other than the last recorded one, or a concurrent transition of
	 * the same record
	 * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction
	 * is active
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no
	 * current market
	 * @throws IllegalStateException if the change's market is not the current market, or if the
	 * change gives a previous status for a record without history (its created entry is missing,
	 * which is the caller's bug, never a race)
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
	 * The record's history in order, from its initial status, scoped to its market.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no
	 * current market
	 * @throws IllegalStateException if {@code marketId} is not the current market
	 */
	List<StatusHistoryEntry> timeline(UUID marketId, String recordType, UUID recordId);

}
