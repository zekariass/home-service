package com.homeservice.api.assignment.persistence;

import java.sql.SQLException;
import java.time.Duration;
import java.util.function.Supplier;

import org.springframework.dao.CannotAcquireLockException;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Bounds how long the current transaction waits for a lock ({@code lock_timeout}, for this
 * transaction only). Used by the transactions the assignment module starts on another connection
 * while its caller's transaction stays open: a lock the caller already holds, such as its market's
 * AuditLog chain, would otherwise keep them waiting for a commit that waits for them. A wait over
 * the bound fails the statement with SQLSTATE 55P03, which {@link #translate} turns into a
 * {@link CannotAcquireLockException}, however it arrives: as a Spring exception from JDBC (which
 * leaves it uncategorised for an advisory lock) or as a {@code jakarta.persistence}
 * {@code PessimisticLockException} or {@code LockTimeoutException} from a JPA lock (such as
 * scheduling's {@code AgreementService.lockForStaffing}), which no repository translates.
 */
@Component
public class LockWaits {

	private final JdbcClient jdbc;

	LockWaits(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private static final String LOCK_NOT_AVAILABLE = "55P03";

	/**
	 * Runs the work, turning a lock wait over the bound (SQLSTATE 55P03 anywhere in the cause chain)
	 * into a {@link CannotAcquireLockException}; any other failure is let through as it is.
	 * @param what what waited, for the message
	 */
	public static <T> T translate(String what, Supplier<T> work) {
		try {
			return work.get();
		}
		catch (RuntimeException ex) {
			if (isLockTimeout(ex)) {
				throw new CannotAcquireLockException(what + " waited longer than its bounded lock wait", ex);
			}
			throw ex;
		}
	}

	private static boolean isLockTimeout(Throwable ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && LOCK_NOT_AVAILABLE.equals(sql.getSQLState())) {
				return true;
			}
		}
		return false;
	}

	/** Sets {@code lock_timeout} for the rest of the current transaction. */
	public void bound(Duration timeout) {
		if (!TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("A lock wait is bounded only inside a transaction");
		}
		this.jdbc.sql("select set_config('lock_timeout', :timeout, true)")
			.param("timeout", timeout.toMillis() + "ms")
			.query(String.class)
			.single();
	}

}
