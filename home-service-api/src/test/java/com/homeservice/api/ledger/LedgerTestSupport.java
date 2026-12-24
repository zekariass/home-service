package com.homeservice.api.ledger;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Helpers for the ledger's integration tests. Ledger rows are append-only, so tests never delete
 * what they wrote: they use fresh providers and references, and assert changes relative to the
 * balances before they started.
 */
final class LedgerTestSupport {

	/** The seeded Ethiopia market (markets module migrations), ETB. */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	/** The seeded Uganda market, UGX. */
	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	private LedgerTestSupport() {
	}

	/** Enters the market's scope, then runs {@code work} in one transaction. */
	static <T> T inTransaction(PlatformTransactionManager transactionManager, UUID marketId, Supplier<T> work) {
		return MarketScope.call(marketId,
				() -> new TransactionTemplate(transactionManager).execute(status -> work.get()));
	}

	/** The SQLSTATE of the first SQL exception in the cause chain, or {@code null} if there is none. */
	static @Nullable String sqlState(@Nullable Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && sql.getSQLState() != null) {
				return sql.getSQLState();
			}
			if (cause.getCause() == cause) {
				break;
			}
		}
		return null;
	}

	/**
	 * Runs {@code sql} in a transaction that is always rolled back, so a statement that the
	 * database should reject cannot do harm if it is accepted.
	 * @return the failure, or {@code null} if the statement was accepted (and rolled back)
	 */
	static @Nullable Throwable failureOfRolledBack(PlatformTransactionManager transactionManager, JdbcClient jdbc,
			String sql) {
		try {
			new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				status.setRollbackOnly();
				jdbc.sql(sql).update();
			});
			return null;
		}
		catch (RuntimeException failure) {
			return failure;
		}
	}

	/**
	 * Inserts a ledger transaction header directly, as a bug or a manual change might, and returns
	 * nothing useful: callers expect the database to refuse it or to check it at commit.
	 */
	static int insertHeader(JdbcClient jdbc, UUID id, UUID marketId, String currency, String rule, String sourceKey,
			@Nullable UUID earningId, @Nullable UUID reversesTransactionId) {
		return jdbc.sql("""
				insert into ledger_transactions (id, market_id, source_key, posting_rule, reference_type, reference_id,
				  currency, earning_id, reverses_transaction_id, actor_type, actor_id, posted_at)
				values (:id, :marketId, :sourceKey, :rule, 'test.manual', :referenceId, :currency, :earningId,
				  :reversesTransactionId, 'STAFF', 'staff-test', :postedAt)""")
			.param("id", id)
			.param("marketId", marketId)
			.param("sourceKey", sourceKey)
			.param("rule", rule)
			.param("referenceId", UuidV7.next())
			.param("currency", currency)
			.param("earningId", earningId)
			.param("reversesTransactionId", reversesTransactionId)
			.param("postedAt", OffsetDateTime.parse("2026-12-20T10:00:00Z"))
			.update();
	}

	/** Inserts one entry directly. */
	static int insertEntry(JdbcClient jdbc, UUID marketId, UUID transactionId, int lineNo, UUID accountId, String side,
			String amount, String currency) {
		return jdbc.sql("""
				insert into ledger_entries (id, market_id, transaction_id, line_no, account_id, side, amount, currency)
				values (:id, :marketId, :transactionId, :lineNo, :accountId, :side, :amount, :currency)""")
			.param("id", UuidV7.next())
			.param("marketId", marketId)
			.param("transactionId", transactionId)
			.param("lineNo", lineNo)
			.param("accountId", accountId)
			.param("side", side)
			.param("amount", new BigDecimal(amount))
			.param("currency", currency)
			.update();
	}

	/** Every message in the cause chain, so a test can find the database's error under Spring's wrappers. */
	static String messages(@Nullable Throwable failure) {
		List<String> messages = new ArrayList<>();
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			messages.add(String.valueOf(cause.getMessage()));
			if (cause.getCause() == cause) {
				break;
			}
		}
		return String.join(" | ", messages);
	}

}
