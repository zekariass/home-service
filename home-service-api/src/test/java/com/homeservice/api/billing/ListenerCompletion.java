package com.homeservice.api.billing;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Waits until the asynchronous event listeners about a test's records have finished: the one wait
 * of {@link BillingFixtures} (agreements and invoices), {@link PaymentFixtures} (intents and
 * attempts) and the Phase 0 exit-criteria fixtures ({@code phase0.Phase0Fixtures}, all four),
 * which is why it is public. A publication in {@code event_publication} is about a record when its serialized event
 * names the record's ID.
 * <p>
 * A publication without a completion date is unfinished, failed ones included. A failed one
 * ({@code FAILED} or {@code ABANDONED}) fails the wait at once, naming its listener: in the
 * {@code test} profile nothing resubmits it, so it would never finish, and a listener that failed
 * is a fault the test should show. The {@code test} profile turns off the event housekeeping and
 * Spring Modulith's staleness monitor (application.yaml): the monitor measures a publication's age
 * with the application {@code Clock}, which tests move on by hours or days, so it would mark a
 * listener that is still running {@code FAILED}, and the clean-up would delete rows under it.
 * <p>
 * A listener's own events are stored in its transaction, so they appear before its publication
 * completes and the wait never ends while a chain of listeners is still running.
 */
public final class ListenerCompletion {

	private static final Duration POLL_INTERVAL = Duration.ofMillis(50);

	private ListenerCompletion() {
	}

	/**
	 * Waits at most {@code timeout} until no publication about {@code recordIds} (read again on
	 * every poll, since listeners make records too) is unfinished and {@code alsoDone} holds.
	 *
	 * @throws AssertionError at once when a publication about the records failed
	 * @throws org.awaitility.core.ConditionTimeoutException when the timeout passes first
	 */
	public static void awaitFinished(JdbcClient jdbc, Duration timeout, Supplier<? extends Collection<UUID>> recordIds,
			BooleanSupplier alsoDone) {
		await().atMost(timeout).pollInterval(POLL_INTERVAL).until(() -> {
			List<String> patterns = recordIds.get().stream().map(id -> "%" + id + "%").toList();
			if (patterns.isEmpty()) {
				return alsoDone.getAsBoolean();
			}
			List<String> failed = failedListeners(jdbc, patterns);
			if (!failed.isEmpty()) {
				throw new AssertionError("Event listeners failed on the test's records: "
						+ failed);
			}
			return unfinished(jdbc, patterns) == 0 && alsoDone.getAsBoolean();
		});
	}

	/**
	 * Runs {@code cleanUp} after {@code wait}, also when the wait fails, and then rethrows the wait's
	 * failure (with a failure of the clean-up attached as suppressed).
	 */
	public static void thenCleanUp(Runnable wait, Runnable cleanUp) {
		Throwable waitFailure = null;
		try {
			wait.run();
		}
		catch (RuntimeException | AssertionError failure) {
			waitFailure = failure;
		}
		try {
			cleanUp.run();
		}
		catch (RuntimeException | AssertionError failure) {
			if (waitFailure == null) {
				throw failure;
			}
			waitFailure.addSuppressed(failure);
		}
		if (waitFailure instanceof RuntimeException runtime) {
			throw runtime;
		}
		if (waitFailure instanceof AssertionError assertion) {
			throw assertion;
		}
	}

	private static List<String> failedListeners(JdbcClient jdbc, List<String> patterns) {
		return jdbc.sql("""
				SELECT listener_id || ' on ' || event_type || ' (' || status || ')' FROM event_publication
				WHERE completion_date IS NULL AND status IN ('FAILED', 'ABANDONED')
				  AND serialized_event LIKE ANY (ARRAY[:patterns])
				ORDER BY publication_date
				""").param("patterns", patterns).query(String.class).list();
	}

	private static long unfinished(JdbcClient jdbc, List<String> patterns) {
		return jdbc.sql("""
				SELECT count(*) FROM event_publication
				WHERE completion_date IS NULL AND serialized_event LIKE ANY (ARRAY[:patterns])
				""").param("patterns", patterns).query(Long.class).single();
	}

}
