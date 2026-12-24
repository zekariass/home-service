package com.homeservice.api.ledger;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.homeservice.api.ledger.persistence.LedgerJdbcRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Writes postings to the ledger, inside the caller's transaction and market scope. The one place
 * that inserts transactions and entries.
 * <p>
 * <b>Idempotency.</b> A posting whose source key the market already has is not written again: the
 * stored transaction is returned if it has the same content, and
 * {@link LedgerIdempotencyConflictException} is thrown if it does not. This relies on PostgreSQL's
 * default READ COMMITTED isolation: {@code INSERT ... ON CONFLICT DO NOTHING} waits for a
 * concurrent transaction holding the same source key, and the following {@code SELECT}, a new
 * statement, sees that transaction's committed row. Under REPEATABLE READ or SERIALIZABLE the
 * replay would fail with a serialization error instead, so callers must not raise the isolation
 * level around a posting.
 * <p>
 * Messages name source keys, rules and transaction IDs, never amounts, lines or provider IDs, so
 * personal financial data does not reach logs.
 */
@Component
class LedgerPoster {

	/** The logging MDC key set by the shared web layer's correlation ID filter. */
	static final String CORRELATION_ID_MDC_KEY = "correlationId";

	private static final Comparator<LedgerAccount> ACCOUNT_ORDER = Comparator
		.comparing((LedgerAccount account) -> account.type())
		.thenComparing(account -> String.valueOf(account.providerId()))
		.thenComparing(LedgerAccount::currency);

	private final LedgerJdbcRepository repository;

	private final CurrencyDefinitions currencies;

	private final Clock clock;

	LedgerPoster(LedgerJdbcRepository repository, CurrencyDefinitions currencies, Clock clock) {
		this.repository = repository;
		this.currencies = currencies;
		this.clock = clock;
	}

	/**
	 * Posts {@code posting}, or returns the transaction already posted for its source key.
	 * @throws ArithmeticException if an amount has more decimal places than its currency allows
	 * @throws LedgerIdempotencyConflictException if the source key was posted with other content
	 * @throws IllegalTransactionStateException if no transaction is active
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no current
	 * market
	 */
	Posted post(Posting posting, Actor actor, @Nullable String reason) {
		Objects.requireNonNull(posting, "posting");
		Objects.requireNonNull(actor, "actor");
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalTransactionStateException("A ledger posting must run inside a transaction");
		}
		UUID marketId = MarketScope.require();
		CurrencyDefinition currency = this.currencies.require(posting.currency());
		posting.lines().forEach(line -> line.amount().requireAligned(currency));
		UUID id = UuidV7.next();
		Instant now = this.clock.instant();
		if (!this.repository.insertTransaction(id, marketId, posting, actor, reason, MDC.get(CORRELATION_ID_MDC_KEY),
				now)) {
			LedgerTransactionView existing = this.repository.findTransactionBySourceKey(marketId, posting.sourceKey())
				.orElseThrow(() -> new IllegalStateException("Source key " + posting.sourceKey() + " conflicted but no "
						+ "transaction has it"));
			requireSameContent(existing, posting);
			return new Posted(existing, false);
		}
		// Accounts are resolved (and created on first use) in a fixed order, so two transactions that
		// create the same new accounts lock them in the same order and cannot deadlock.
		Map<LedgerAccount, UUID> accountIds = new LinkedHashMap<>();
		posting.lines()
			.stream()
			.map(PostingLine::account)
			.distinct()
			.sorted(ACCOUNT_ORDER)
			.forEach(account -> accountIds.put(account, this.repository.accountId(marketId, account, now)));
		int lineNo = 1;
		for (PostingLine line : posting.lines()) {
			this.repository.insertEntry(UuidV7.next(), marketId, id, lineNo++, accountIds.get(line.account()), line);
		}
		LedgerTransactionView posted = this.repository.findTransaction(marketId, id)
			.orElseThrow(() -> new IllegalStateException("Ledger transaction " + id + " was not stored"));
		return new Posted(posted, true);
	}

	private static void requireSameContent(LedgerTransactionView existing, Posting posting) {
		if (!existing.postingRule().equals(posting.rule())) {
			throw conflict(posting, existing, "another posting rule");
		}
		if (!existing.reference().equals(posting.reference())) {
			throw conflict(posting, existing, "another reference");
		}
		if (!Objects.equals(existing.earningId(), posting.earningId())
				|| !Objects.equals(existing.reversesTransactionId(), posting.reversesTransactionId())) {
			throw conflict(posting, existing, "another earning or reversed transaction");
		}
		if (!existing.lines().equals(posting.lines())) {
			throw conflict(posting, existing, "other lines");
		}
	}

	private static LedgerIdempotencyConflictException conflict(Posting posting, LedgerTransactionView existing,
			String what) {
		return new LedgerIdempotencyConflictException(posting.sourceKey(),
				"transaction " + existing.id() + " has " + what);
	}

	/**
	 * A posted transaction, and whether this call created it ({@code false} when the source key
	 * had been posted before).
	 */
	record Posted(LedgerTransactionView transaction, boolean created) {

	}

}
