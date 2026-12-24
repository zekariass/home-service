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
	AuditChainVerification verifyChain(@Nullable UUID marketId);

}
