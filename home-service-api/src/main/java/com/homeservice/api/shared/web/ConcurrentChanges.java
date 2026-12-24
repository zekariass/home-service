package com.homeservice.api.shared.web;

import java.lang.reflect.InvocationTargetException;
import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import jakarta.persistence.OptimisticLockException;

import org.hibernate.StaleStateException;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ResponseStatus;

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
 * The walk stops at the first exception that declares its own status (with
 * {@link ResponseStatus}, or as an {@link ErrorResponse}): a module that has answered a lost race
 * with its own exception keeps that decision, even when another exception wraps it.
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

	/**
	 * The exception in the chain that reports a concurrent change, or null if there is none
	 * before the first exception with a status of its own.
	 */
	static @Nullable Throwable find(Throwable exception) {
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable current = exception; current != null && seen.add(current); current = current.getCause()) {
			if (isConcurrentChange(current)) {
				return current;
			}
			if (declaresItsOwnStatus(current)) {
				return null;
			}
		}
		return null;
	}

	/**
	 * What the log may say about a concurrent change, beyond class names: the message of a
	 * {@link ConcurrentChangeConflict} (documented as safe to log), or the name of the violated
	 * exclusion constraint (schema metadata). Never an exception message that can carry SQL or key
	 * values. Empty when there is nothing safe to add.
	 */
	static String diagnostic(Throwable exception, Throwable conflict) {
		if (conflict instanceof ConcurrentChangeConflict && conflict.getMessage() != null) {
			return conflict.getMessage();
		}
		if (conflict instanceof SQLException sql) {
			String constraint = constraintName(exception, sql);
			return (constraint != null) ? "constraint " + constraint : "";
		}
		return "";
	}

	private static boolean isConcurrentChange(Throwable exception) {
		return exception instanceof OptimisticLockingFailureException || exception instanceof OptimisticLockException
				|| exception instanceof StaleStateException || exception instanceof ConcurrentChangeConflict
				|| (exception instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState()));
	}

	private static boolean declaresItsOwnStatus(Throwable exception) {
		return exception instanceof ErrorResponse
				|| AnnotatedElementUtils.findMergedAnnotation(exception.getClass(), ResponseStatus.class) != null;
	}

	/** Hibernate's constraint name if it translated the violation, else the PostgreSQL driver's. */
	private static @Nullable String constraintName(Throwable exception, SQLException violation) {
		Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable current = exception; current != null && seen.add(current); current = current.getCause()) {
			if (current instanceof ConstraintViolationException hibernate && hibernate.getConstraintName() != null) {
				return hibernate.getConstraintName();
			}
		}
		return serverErrorConstraint(violation);
	}

	/**
	 * {@code PSQLException.getServerErrorMessage().getConstraint()}, the constraint name PostgreSQL
	 * reports in its own field (not parsed from the localised message). Called reflectively
	 * because the driver is a runtime-only dependency; any other driver gives null.
	 */
	private static @Nullable String serverErrorConstraint(SQLException violation) {
		try {
			Object serverError = violation.getClass().getMethod("getServerErrorMessage").invoke(violation);
			if (serverError == null) {
				return null;
			}
			return (serverError.getClass().getMethod("getConstraint").invoke(serverError) instanceof String name)
					? name : null;
		}
		catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException ex) {
			return null;
		}
	}

}
