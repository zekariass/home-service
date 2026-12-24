package com.homeservice.api.shared.work;

import static com.homeservice.api.shared.work.SqlTimestamps.timestamp;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.shared.market.MarketScope;

/**
 * A table of work items processed exactly once by a cluster of workers. The table has the columns
 * {@code id, status, attempts, next_attempt_at, last_error, locked_by, locked_until}, a key
 * column that selects the handler, and a column for the time the item was done.
 * <p>
 * Processing an item takes two steps:
 * <ol>
 * <li>{@link #claim}: a short transaction leases due items to one worker with
 * {@code FOR UPDATE SKIP LOCKED}, so concurrent workers never claim the same item. A lease that
 * runs out (the worker crashed) makes the item claimable again.</li>
 * <li>{@link #execute}: a second transaction locks the item again ({@code FOR UPDATE}), re-checks
 * that it is still pending and due, runs the work, and marks the item done. The work's own
 * database changes and the "done" mark commit together or not at all, so even when two workers
 * end up with the same item (an expired lease) the second one sees it done and skips it.</li>
 * </ol>
 * When the work throws, its transaction rolls back and a separate transaction counts the attempt,
 * stores the error and either schedules the next attempt with backoff or marks the item dead.
 * <p>
 * The SQL is built from the constant table and column names in {@link Definition}, never from
 * input; all values are bound parameters.
 *
 * @param <T> the work item as the handler sees it
 */
public final class DurableWorkQueue<T> {

	private static final Logger log = LoggerFactory.getLogger(DurableWorkQueue.class);

	private static final int MAX_ERROR_LENGTH = 2000;

	/**
	 * The table and its vocabulary.
	 *
	 * @param table the table name
	 * @param keyColumn the column that selects the handler, for example {@code action}
	 * @param pendingStatus status of items waiting to be processed
	 * @param doneStatus status of items processed successfully
	 * @param deadStatus status of items that ran out of attempts
	 * @param doneAtColumn column set to the time the item was done
	 * @param marketColumn the item's market ({@code null} for platform-wide work), entered with
	 *     {@link MarketScope} before the work's transaction starts
	 */
	public record Definition(String table, String keyColumn, String pendingStatus, String doneStatus,
			String deadStatus, String doneAtColumn, String marketColumn) {
	}

	/**
	 * An item leased to a worker.
	 *
	 * @param id the item
	 * @param marketId its market, or {@code null} for platform-wide work
	 */
	public record Claim(UUID id, @Nullable UUID marketId) {
	}

	/** What {@link #execute} did with an item. */
	public enum Outcome {

		/** The work ran and the item is done. */
		DONE,

		/** The work failed; another attempt is scheduled. */
		RETRY_SCHEDULED,

		/** The work failed for the last allowed time; the item is dead. */
		DEAD,

		/** The item was no longer pending or due (done, cancelled or rescheduled meanwhile). */
		SKIPPED

	}

	private final Definition definition;

	private final JdbcClient jdbc;

	private final TransactionTemplate transactions;

	private final Clock clock;

	private final RowMapper<T> rowMapper;

	public DurableWorkQueue(Definition definition, JdbcClient jdbc, PlatformTransactionManager transactionManager,
			Clock clock, RowMapper<T> rowMapper) {
		this.definition = definition;
		this.jdbc = jdbc;
		this.transactions = new TransactionTemplate(transactionManager);
		this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.clock = clock;
		this.rowMapper = rowMapper;
	}

	public Definition definition() {
		return definition;
	}

	/**
	 * Leases up to {@code limit} due, unclaimed items whose key is one of {@code keys} to
	 * {@code workerId} until now plus {@code lease}, and returns their IDs.
	 */
	public List<Claim> claim(String workerId, Collection<String> keys, int limit, Duration lease) {
		if (keys.isEmpty() || limit < 1) {
			return List.of();
		}
		// The candidates are a MATERIALIZED CTE so they are selected (and locked) exactly once. As an
		// "id IN (subquery)" PostgreSQL may run the subquery more than once, and with SKIP LOCKED
		// every run can return other rows, claiming more than the limit.
		String sql = """
				WITH candidates AS MATERIALIZED (
				  SELECT id FROM %1$s
				  WHERE status = :pending
				    AND next_attempt_at <= :now
				    AND (locked_until IS NULL OR locked_until < :now)
				    AND %2$s IN (:keys)
				  ORDER BY next_attempt_at
				  LIMIT :limit
				  FOR UPDATE SKIP LOCKED)
				UPDATE %1$s AS item SET locked_by = :worker, locked_until = :leaseUntil
				FROM candidates
				WHERE item.id = candidates.id
				RETURNING item.id, item.%3$s AS market_id
				""".formatted(definition.table(), definition.keyColumn(), definition.marketColumn());
		List<Claim> claimed = transactions.execute(status -> {
			Instant now = clock.instant();
			return jdbc.sql(sql)
				.param("worker", workerId)
				.param("leaseUntil", timestamp(now.plus(lease)))
				.param("pending", definition.pendingStatus())
				.param("now", timestamp(now))
				.param("keys", List.copyOf(keys))
				.param("limit", limit)
				.query((rs, rowNum) -> new Claim(rs.getObject("id", UUID.class), rs.getObject("market_id", UUID.class)))
				.list();
		});
		return claimed == null ? List.of() : claimed;
	}

	/**
	 * Runs {@code work} on the item in one transaction and marks it done, or records the failure.
	 * The transaction is limited to {@code timeout}, which should be shorter than the claim's lease.
	 * <p>
	 * The item's market, if it has one, is entered with {@link MarketScope} first, so the work's
	 * transaction (and every JPA query in it) is scoped to that market (AGENTS.md section 6).
	 * <p>
	 * While the work runs, its transaction holds the item's row lock, so other workers' claims skip
	 * the item even after the lease has run out. If this worker instead stalls between claiming and
	 * executing, and another worker takes the item over and completes it, this execution finds it
	 * done and skips it.
	 */
	public Outcome execute(Claim claim, Consumer<T> work, RetryPolicy retryPolicy, Duration timeout) {
		UUID marketId = claim.marketId();
		if (marketId == null) {
			return execute(claim.id(), work, retryPolicy, timeout);
		}
		return MarketScope.call(marketId, () -> execute(claim.id(), work, retryPolicy, timeout));
	}

	private Outcome execute(UUID id, Consumer<T> work, RetryPolicy retryPolicy, Duration timeout) {
		String lockSql = """
				SELECT * FROM %s WHERE id = :id AND status = :pending AND next_attempt_at <= :now FOR UPDATE
				""".formatted(definition.table());
		String doneSql = """
				UPDATE %s SET status = :done, %s = :now, attempts = attempts + 1, last_error = NULL,
				  locked_by = NULL, locked_until = NULL
				WHERE id = :id
				""".formatted(definition.table(), definition.doneAtColumn());
		TransactionTemplate workTransaction = new TransactionTemplate(transactions.getTransactionManager(),
				transactions);
		workTransaction.setTimeout(Math.max(1, (int) timeout.toSeconds()));
		try {
			Boolean done = workTransaction.execute(status -> {
				Optional<T> item = jdbc.sql(lockSql)
					.param("id", id)
					.param("pending", definition.pendingStatus())
					.param("now", timestamp(clock.instant()))
					.query(rowMapper)
					.optional();
				if (item.isEmpty()) {
					return false;
				}
				work.accept(item.get());
				jdbc.sql(doneSql)
					.param("done", definition.doneStatus())
					.param("now", timestamp(clock.instant()))
					.param("id", id)
					.update();
				return true;
			});
			return Boolean.TRUE.equals(done) ? Outcome.DONE : Outcome.SKIPPED;
		}
		catch (VirtualMachineError fatal) {
			throw fatal;
		}
		catch (RuntimeException | Error failure) {
			// Assertion and linkage errors count as failed attempts too, so they end in the dead state
			// instead of being retried forever.
			return recordFailure(id, failure, retryPolicy);
		}
	}

	/**
	 * Gives up the leases {@code workerId} still holds, so other workers can claim the items now.
	 * Items locked at this moment (a handler still running, here or elsewhere) are skipped rather
	 * than waited for, so a hung handler cannot stall shutdown; their leases simply run out.
	 */
	public int release(String workerId) {
		String sql = """
				WITH held AS MATERIALIZED (
				  SELECT id FROM %1$s WHERE locked_by = :worker AND status = :pending FOR UPDATE SKIP LOCKED)
				UPDATE %1$s AS item SET locked_by = NULL, locked_until = NULL
				FROM held
				WHERE item.id = held.id
				""".formatted(definition.table());
		Integer released = transactions.execute(status -> jdbc.sql(sql)
			.param("worker", workerId)
			.param("pending", definition.pendingStatus())
			.update());
		return released == null ? 0 : released;
	}

	private Outcome recordFailure(UUID id, Throwable failure, RetryPolicy retryPolicy) {
		String attemptsSql = """
				SELECT attempts FROM %s WHERE id = :id AND status = :pending FOR UPDATE
				""".formatted(definition.table());
		String failureSql = """
				UPDATE %s SET attempts = :attempts, last_error = :error, status = :status,
				  next_attempt_at = :nextAttemptAt, locked_by = NULL, locked_until = NULL
				WHERE id = :id
				""".formatted(definition.table());
		Outcome outcome = transactions.execute(status -> {
			Optional<Integer> previousAttempts = jdbc.sql(attemptsSql)
				.param("id", id)
				.param("pending", definition.pendingStatus())
				.query(Integer.class)
				.optional();
			if (previousAttempts.isEmpty()) {
				return Outcome.SKIPPED;
			}
			int attempts = previousAttempts.get() + 1;
			boolean dead = retryPolicy.isExhausted(attempts);
			Instant now = clock.instant();
			Instant nextAttemptAt = dead ? now : now.plus(retryPolicy.backoffAfter(attempts));
			jdbc.sql(failureSql)
				.param("attempts", attempts)
				.param("error", describe(failure))
				.param("status", dead ? definition.deadStatus() : definition.pendingStatus())
				.param("nextAttemptAt", timestamp(nextAttemptAt))
				.param("id", id)
				.update();
			if (dead) {
				log.error("{} {} failed attempt {} and is now {}", definition.table(), id, attempts,
						definition.deadStatus(), failure);
				return Outcome.DEAD;
			}
			log.warn("{} {} failed attempt {}; next attempt at {}", definition.table(), id, attempts, nextAttemptAt,
					failure);
			return Outcome.RETRY_SCHEDULED;
		});
		return outcome == null ? Outcome.SKIPPED : outcome;
	}

	/**
	 * The stored error: exception type and message, truncated. Handlers must not put personal data
	 * in exception messages (AGENTS.md section 7).
	 */
	private static String describe(Throwable failure) {
		String text = failure.getClass().getName() + ": " + failure.getMessage();
		return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
	}

}
