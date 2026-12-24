package com.homeservice.api.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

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

	/** Every message in the cause chain, so a test can find the database's error under Spring's wrappers. */
	static String messages(Throwable failure) {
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
