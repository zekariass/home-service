package com.homeservice.api.assignment.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.SQLException;

import jakarta.persistence.PessimisticLockException;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.UncategorizedDataAccessException;

/**
 * A lock wait over the bound (SQLSTATE 55P03) becomes a {@link CannotAcquireLockException} however
 * it arrives: from JDBC as a Spring exception, or from a JPA lock as a {@code jakarta.persistence}
 * exception that no repository translated. Anything else is let through as it is.
 */
class LockWaitsTests {

	@Test
	void aJdbcLockTimeoutBecomesCannotAcquireLock() {
		RuntimeException jdbc = new UncategorizedDataAccessException("example", lockNotAvailable()) {
		};

		assertThatExceptionOfType(CannotAcquireLockException.class)
			.isThrownBy(() -> LockWaits.translate("A test", () -> {
				throw jdbc;
			}))
			.withCause(jdbc);
	}

	@Test
	void aJpaLockTimeoutBecomesCannotAcquireLock() {
		PessimisticLockException jpa = new PessimisticLockException("example", lockNotAvailable());

		assertThatExceptionOfType(CannotAcquireLockException.class)
			.isThrownBy(() -> LockWaits.translate("A test", () -> {
				throw jpa;
			}))
			.withCause(jpa);
	}

	@Test
	void anyOtherFailureIsLetThroughAsItIs() {
		PessimisticLockException deadlock = new PessimisticLockException("example",
				new SQLException("example", "40P01"));

		assertThat(catchThrowable(() -> LockWaits.translate("A test", () -> {
			throw deadlock;
		}))).isSameAs(deadlock);
	}

	private static SQLException lockNotAvailable() {
		return new SQLException("example", "55P03");
	}

}
