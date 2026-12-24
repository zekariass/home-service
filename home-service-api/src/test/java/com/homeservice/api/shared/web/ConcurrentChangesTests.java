package com.homeservice.api.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import jakarta.persistence.OptimisticLockException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.shared.persistence.ConcurrentChangeConflict;

/**
 * The cause-chain walk of {@link ConcurrentChanges}: it ends on a cyclic chain, and it only looks
 * at what it is told to.
 */
class ConcurrentChangesTests {

	@Test
	@Timeout(value = 5, threadMode = ThreadMode.SEPARATE_THREAD)
	void aCyclicCauseChainWithoutAConflictEnds() {
		RuntimeException a = new RuntimeException("a");
		RuntimeException b = new RuntimeException("b", a);
		a.initCause(b);

		assertThat(ConcurrentChanges.find(a)).isNull();
		assertThat(ConcurrentChanges.find(b)).isNull();
	}

	@Test
	@Timeout(value = 5, threadMode = ThreadMode.SEPARATE_THREAD)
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

		assertThat(ConcurrentChanges.diagnostic(violation)).isEmpty();
	}

	@Test
	void theDriverNamesTheViolatedConstraintButNotTheValues() {
		PSQLException violation = new PSQLException(new ServerErrorMessage(
				"SERROR\0C23P01\0MKey (slot)=(fake) conflicts\0ntest_one_per_slot\0"));

		assertThat(ConcurrentChanges.diagnostic(violation)).isEqualTo("constraint test_one_per_slot");
	}

	@Test
	void anExceptionWithItsOwnStatusKeepsItEvenWhenMarkedAsAConflict() {
		// Re-review nit N-d of #35: the marker's documentation promises this.
		RuntimeException wrapper = new RuntimeException("wrapper", new AnsweredRace());

		assertThat(ConcurrentChanges.find(wrapper)).isNull();
		assertThat(ConcurrentChanges.find(new RuntimeException("wrapper", new UnansweredRace())))
			.isInstanceOf(UnansweredRace.class);
	}

	/** A module's answer to a lost race, with a status of its own. */
	@ResponseStatus(HttpStatus.CONFLICT)
	static final class AnsweredRace extends RuntimeException implements ConcurrentChangeConflict {

		private static final long serialVersionUID = 1L;

	}

	static final class UnansweredRace extends RuntimeException implements ConcurrentChangeConflict {

		private static final long serialVersionUID = 1L;

	}

}
