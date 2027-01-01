package com.homeservice.api.promotions;

import static com.homeservice.api.billing.BillingFixtures.inEthiopia;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.shared.market.MarketScope;

/**
 * A deterministic race on a customer's credit account (LOCK ORDER step 3), in Ethiopia: this test
 * holds the account's row lock in a transaction, runs {@code waiting} on another thread, and once
 * that thread waits for the lock (seen in {@code pg_stat_activity}), makes the change in the
 * holding transaction and commits, so the waiting work goes on only after the change.
 */
final class CreditAccountLock {

	private final JdbcClient jdbc;

	private final PlatformTransactionManager transactions;

	CreditAccountLock(JdbcClient jdbc, PlatformTransactionManager transactions) {
		this.jdbc = jdbc;
		this.transactions = transactions;
	}

	/**
	 * @return what {@code waiting} answered, or the runtime exception it got
	 * @throws AssertionError if {@code waiting} ended without waiting for the account
	 */
	Object whileWaiting(UUID customerId, Supplier<Object> waiting, Runnable change) throws Exception {
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<Object> answer = inEthiopia(() -> new TransactionTemplate(this.transactions).execute(status -> {
				lockAccount(customerId);
				Future<Object> waited = pool.submit(() -> run(waiting));
				awaitWaiting(waited);
				change.run();
				return waited;
			}));
			return answer.get(60, TimeUnit.SECONDS);
		}
		finally {
			pool.shutdownNow();
		}
	}

	/**
	 * Runs {@code work} on another thread while this test holds the customer's credit account, and
	 * answers what it answered (or the exception it got) without releasing the lock first: work
	 * that waited for the lock would time out here.
	 */
	Object whileHeld(UUID customerId, Supplier<Object> work) throws Exception {
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			return inEthiopia(() -> new TransactionTemplate(this.transactions).execute(status -> {
				lockAccount(customerId);
				try {
					return pool.submit(() -> run(work)).get(20, TimeUnit.SECONDS);
				}
				catch (Exception ex) {
					throw new AssertionError("The work did not end while the account was held", ex);
				}
			}));
		}
		finally {
			pool.shutdownNow();
		}
	}

	private void lockAccount(UUID customerId) {
		this.jdbc.sql("""
				select id from service_credit_accounts
				where market_id = :market and customer_id = :customer
				for update
				""").param("market", MarketScope.require()).param("customer", customerId).query(UUID.class).single();
	}

	private static Object run(Supplier<Object> work) {
		try {
			return work.get();
		}
		catch (RuntimeException ex) {
			return ex;
		}
	}

	private void awaitWaiting(Future<Object> waiting) {
		long until = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (waitingForACreditAccount() == 0) {
			if (waiting.isDone()) {
				throw new AssertionError("It ended without waiting for the credit account: " + outcomeOf(waiting));
			}
			if (System.nanoTime() - until > 0) {
				throw new AssertionError("Nothing waited for the credit account");
			}
			try {
				Thread.sleep(20);
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw new AssertionError(interrupted);
			}
		}
	}

	private long waitingForACreditAccount() {
		// The statistics views are a snapshot per transaction, and this runs in the holding one.
		this.jdbc.sql("select pg_stat_clear_snapshot()").query((row, number) -> 1).list();
		return this.jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				  and query ilike '%service_credit_accounts%for update%'
				""").query(Long.class).single();
	}

	private static Object outcomeOf(Future<Object> done) {
		try {
			return done.get();
		}
		catch (Exception ex) {
			return ex;
		}
	}

}
