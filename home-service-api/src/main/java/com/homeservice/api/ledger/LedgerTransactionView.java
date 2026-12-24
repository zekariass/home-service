package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * A stored ledger transaction with its entries. Transactions are never changed; a correction is
 * a new transaction that reverses this one ({@link #reversesTransactionId()} on the reversal).
 *
 * @param id the transaction's ID (UUIDv7)
 * @param sourceKey the business event it records, unique per market
 * @param postingRule the posting rule that built it
 * @param reference the business record it is about
 * @param currency its one currency
 * @param earningId the earning whose lifecycle it belongs to, if any
 * @param reversesTransactionId the transaction it reverses, if it is a reversal
 * @param actor who caused it
 * @param reason why, for corrections and reversals
 * @param correlationId the request's correlation ID, if there was one
 * @param postedAt when it was posted (UTC)
 * @param entries its entries, in line order
 */
public record LedgerTransactionView(UUID id, String sourceKey, String postingRule, LedgerReference reference,
		String currency, @Nullable UUID earningId, @Nullable UUID reversesTransactionId, Actor actor,
		@Nullable String reason, @Nullable String correlationId, Instant postedAt, List<LedgerEntryView> entries) {

	public LedgerTransactionView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(sourceKey, "sourceKey");
		Objects.requireNonNull(postingRule, "postingRule");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(actor, "actor");
		Objects.requireNonNull(postedAt, "postedAt");
		entries = List.copyOf(entries);
	}

	/** The entries as posting lines, in order. */
	public List<PostingLine> lines() {
		return this.entries.stream().map(LedgerEntryView::toLine).toList();
	}

}
