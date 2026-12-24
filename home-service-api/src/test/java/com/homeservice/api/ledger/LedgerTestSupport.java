package com.homeservice.api.ledger;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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
