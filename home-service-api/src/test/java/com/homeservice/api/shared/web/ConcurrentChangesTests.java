package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The cause-chain walk of {@link ConcurrentChanges}: it ends on a cyclic chain, and it only looks
 * at what it is told to.
 */
class ConcurrentChangesTests {

	@Test
	@Timeout(5)
	void aCyclicCauseChainWithoutAConflictEnds() {
		RuntimeException a = new RuntimeException("a");
		RuntimeException b = new RuntimeException("b", a);
		a.initCause(b);

		assertThat(ConcurrentChanges.find(a)).isNull();
		assertThat(ConcurrentChanges.find(b)).isNull();
	}

	@Test
	@Timeout(5)
	void aConflictInACyclicCauseChainIsFound() {
		RuntimeException a = new RuntimeException("a");
		OptimisticLockException conflict = new OptimisticLockException("conflict", a);
		RuntimeException b = new RuntimeException("b", conflict);
		a.initCause(b);

		assertThat(ConcurrentChanges.find(a)).isSameAs(conflict);
	}

	@Test
	void anSqlExceptionWithoutAServerErrorMessageHasNoConstraintToLog() {
		SQLException violation = new SQLException("Key (slot)=(fake) conflicts", ConcurrentChanges.EXCLUSION_VIOLATION);

		assertThat(ConcurrentChanges.diagnostic(violation, violation)).isEmpty();
	}

}
