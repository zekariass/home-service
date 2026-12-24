package com.homeservice.api.administration;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The tamper-evident audit log of high-impact administrative and financial actions (Design §8.5,
 * §9.2, §15.5), for example refunds, payout batches, pricing changes and manual payment-status
 * changes.
 * <p>
 * <b>Tamper evidence.</b> Each market has its own hash chain, and actions without a market use
 * the platform chain. Every entry stores the SHA-256 hash of the previous entry together with a
 * hash of its own content, so {@link #verifyChain} detects an entry that was changed or deleted.
 * The database also rejects updates and deletes.
 * <p>
 * <b>Writing.</b> Call {@link #append} in the transaction that performs the action, so the action
 * and its audit entry are committed or rolled back together. It requires an active transaction
 * and fails without one. Appends to the same chain from parallel transactions are serialised
 * until the appending transaction ends, so keep audited transactions short. The correlation ID is
 * taken from the logging MDC, and the time from the injected {@code Clock}.
 * <p>
 * <b>Market scope.</b> This works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one. Every method that
 * takes a market requires it to be the current market (entered before the transaction starts),
 * and throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without one or
 * {@link IllegalStateException} for another market. Only the platform chain ({@code null} market)
 * may be used with or without a current market.
 * <p>
 * <b>Lock order.</b> A transaction that appends to several chains holds a lock on each until it
 * ends. To avoid deadlocks, append to market chains first, in ascending market ID order, and to
 * the platform chain last.
 * <p>
 * <b>Limits.</b> A hash chain on its own cannot show that entries were removed from its end, or
 * that someone with full database access rewrote and re-hashed it. Store
 * {@link AuditChainVerification#anchor()} outside the database from time to time, and pass it to
 * {@link #verifyChain(UUID, AuditChainAnchor)}.
 */
public interface AuditLog {

	/** The chain of actions that belong to no market. */
	String PLATFORM_CHAIN = "platform";

	/**
	 * Appends one entry to the chain of the record's market, after redacting its details.
	 * @return the stored entry
	 * @throws org.springframework.transaction.IllegalTransactionStateException if no transaction
	 * is active
	 */
	AuditEntry append(AuditRecord record);

	/**
	 * The entries about one record, oldest first.
	 * @param marketId the record's market, or {@code null} for platform-wide entries
	 */
	List<AuditEntry> entriesFor(@Nullable UUID marketId, String targetType, String targetId);

	/**
	 * Checks one chain from its first entry to its last: that no sequence number is missing, that
	 * every entry links to the one before, and that every entry's content still matches its hash.
	 * @param marketId the market whose chain to check, or {@code null} for the platform chain
	 */
	default AuditChainVerification verifyChain(@Nullable UUID marketId) {
		return verifyChain(marketId, null);
	}

	/**
	 * Checks one chain as {@link #verifyChain(UUID)} does, and also against an anchor recorded
	 * earlier outside the database: the chain must still reach the anchored entry
	 * ({@link AuditChainVerification.Kind#TRUNCATED} otherwise), and that entry must still have the
	 * anchored hash ({@link AuditChainVerification.Kind#ANCHOR_MISMATCH} otherwise).
	 * @param marketId the market whose chain to check, or {@code null} for the platform chain
	 * @param expected the anchor to check against, or {@code null} for none
	 */
	AuditChainVerification verifyChain(@Nullable UUID marketId, @Nullable AuditChainAnchor expected);

}
