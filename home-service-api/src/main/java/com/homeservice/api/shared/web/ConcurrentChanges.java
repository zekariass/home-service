package com.homeservice.api.shared.web;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import jakarta.persistence.OptimisticLockException;

import org.hibernate.StaleStateException;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.OptimisticLockingFailureException;

import com.homeservice.api.shared.persistence.ConcurrentChangeConflict;

/**
 * Recognises an exception that reports a lost race with another transaction's change of the same
 * record, which the API answers with the 409 concurrent-change problem. The exception itself or
 * any of its causes counts:
 * <ul>
 * <li>an optimistic-locking failure: Spring's {@link OptimisticLockingFailureException} (which
 * includes {@code ObjectOptimisticLockingFailureException}), JPA's {@link OptimisticLockException}
 * or Hibernate's {@link StaleStateException}, as thrown before or without exception
 * translation;</li>
 * <li>an exception marked {@link ConcurrentChangeConflict}, such as the administration module's
 * {@code StatusHistoryConflictException};</li>
 * <li>a PostgreSQL exclusion-constraint violation (SQLState {@value #EXCLUSION_VIOLATION}). In this
 * codebase an exclusion constraint backs a check the owning module makes first (for example that
 * two open visits of one agreement never start at once), so the database refusing it means a
 * concurrent transaction won the race, and a retry gets the module's own answer.</li>
 * </ul>
 * <p>
 * Unique-constraint violations (SQLState 23505) are deliberately not included: they also report
 * duplicates a retry cannot fix (a code that already exists) and programming errors, and modules
 * that expect one translate it themselves. Pessimistic-lock failures (lock timeouts, deadlocks,
 * serialization failures) are not included either; they stay unexpected errors, logged with their
 * stack traces.
 */
final class ConcurrentChanges {

	/** PostgreSQL's {@code exclusion_violation}. */
	static final String EXCLUSION_VIOLATION = "23P01";

	private ConcurrentChanges() {
	}

	/** The exception in the chain that reports a concurrent change, or null if there is none. */
	static @Nullable Throwable find(Throwable exception) {
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable current = exception; current != null && seen.add(current); current = current.getCause()) {
			if (isConcurrentChange(current)) {
				return current;
			}
		}
		return null;
	}

	private static boolean isConcurrentChange(Throwable exception) {
		return exception instanceof OptimisticLockingFailureException || exception instanceof OptimisticLockException
				|| exception instanceof StaleStateException || exception instanceof ConcurrentChangeConflict
				|| (exception instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState()));
	}

}
