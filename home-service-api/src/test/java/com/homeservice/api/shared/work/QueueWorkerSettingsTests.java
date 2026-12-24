package com.homeservice.api.shared.work;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** A worker's execution timeout must be shorter than its lease; this is checked at startup. */
class QueueWorkerSettingsTests {

	private static final RetryPolicy RETRIES = new RetryPolicy(3, Duration.ZERO, Duration.ZERO, 1.0);

	@Test
	void acceptsAnExecutionTimeoutShorterThanTheLease() {
		assertThatNoException().isThrownBy(() -> settings(Duration.ofMinutes(5), Duration.ofMinutes(4), 20));
	}

	@Test
	void rejectsAnExecutionTimeoutThatIsNotShorterThanTheLease() {
		assertThatIllegalArgumentException().isThrownBy(() -> settings(Duration.ofMinutes(5), Duration.ofMinutes(5), 20))
			.withMessageContaining("shorter than the lease");
		assertThatIllegalArgumentException().isThrownBy(() -> settings(Duration.ofMinutes(5), Duration.ofMinutes(6), 20));
	}

	@Test
	void rejectsAnExecutionTimeoutBelowOneSecond() {
		// Spring's transaction timeout has whole seconds.
		assertThatIllegalArgumentException()
			.isThrownBy(() -> settings(Duration.ofMinutes(5), Duration.ofMillis(500), 20));
	}

	@Test
	void rejectsANonPositiveBatchSize() {
		assertThatIllegalArgumentException().isThrownBy(() -> settings(Duration.ofMinutes(5), Duration.ofMinutes(4), 0));
	}

	private static QueueWorker.Settings settings(Duration lease, Duration executionTimeout, int batchSize) {
		return new QueueWorker.Settings("test-worker", Duration.ofSeconds(1), batchSize, lease, executionTimeout, RETRIES,
				Duration.ofSeconds(10));
	}

}
