package com.homeservice.api.shared.market;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The current market: the market whose data the running code reads and writes (Design §15.9).
 * <p>
 * Hibernate reads it when a session opens, which in Spring is when a transaction starts (or, with
 * no transaction, when a repository call runs). From then on every query on a
 * {@link com.homeservice.api.shared.persistence.MarketScopedEntity market-scoped entity} is
 * restricted to that market, and every insert is stamped with it. Without a current market such
 * queries return nothing and inserts are rejected with {@link MarketScopeRequiredException}.
 * Platform reference data (currencies, languages, markets) is not market-scoped and is readable
 * either way.
 * <p>
 * <b>Enter the scope before the transaction.</b> Because a session keeps the market it was opened
 * with, entering a different market while a transaction is active would leave queries on the old
 * one. {@link #run} and {@link #call} therefore throw {@link IllegalStateException} in that case.
 * Code that works through several markets (a nightly job, for example) enters each market's scope
 * and starts one transaction inside each.
 * <p>
 * The binding is a {@link ScopedValue}: it belongs to the calling thread for the duration of the
 * call and cannot leak into a later request on the same thread. Work handed to another thread
 * (an executor, {@code @Async}) does not inherit it and must enter the scope again.
 */
public final class MarketScope {

	/**
	 * The market identifier Hibernate gets when there is no current market. It matches no row, so
	 * scoped queries return nothing; it is never a real market's ID.
	 */
	static final UUID NO_MARKET = new UUID(0L, 0L);

	private static final ScopedValue<UUID> CURRENT = ScopedValue.newInstance();

	private MarketScope() {
	}

	/** The current market's ID, if code is running inside a market scope. */
	public static Optional<UUID> current() {
		return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
	}

	/**
	 * The current market's ID. Use it to scope jOOQ and JDBC queries, which Hibernate does not.
	 * @throws MarketScopeRequiredException if there is no current market
	 */
	public static UUID require() {
		return current().orElseThrow(MarketScopeRequiredException::new);
	}

	/**
	 * Runs {@code operation} with {@code marketId} as the current market.
	 * @throws IllegalStateException if a transaction is active and the current market differs
	 */
	public static void run(UUID marketId, Runnable operation) {
		checkCanEnter(marketId);
		ScopedValue.where(CURRENT, marketId).run(operation);
	}

	/**
	 * Calls {@code operation} with {@code marketId} as the current market and returns its result.
	 * @throws IllegalStateException if a transaction is active and the current market differs
	 */
	public static <T> T call(UUID marketId, Supplier<T> operation) {
		checkCanEnter(marketId);
		return ScopedValue.where(CURRENT, marketId).call(operation::get);
	}

	/** For the request filter, which has to pass checked servlet exceptions through. */
	static <T, X extends Throwable> T callThrowing(UUID marketId, ScopedValue.CallableOp<T, X> operation) throws X {
		checkCanEnter(marketId);
		return ScopedValue.where(CURRENT, marketId).call(operation);
	}

	private static void checkCanEnter(UUID marketId) {
		Objects.requireNonNull(marketId, "marketId");
		if (NO_MARKET.equals(marketId)) {
			throw new IllegalArgumentException("Not a market ID: " + marketId);
		}
		if (TransactionSynchronizationManager.isActualTransactionActive()
				&& !current().map(marketId::equals).orElse(false)) {
			throw new IllegalStateException("Cannot enter the scope of market " + marketId + " inside a transaction"
					+ " that started in " + current().map(id -> "market " + id).orElse("no market")
					+ ": enter the market scope before the transaction starts");
		}
	}

}
