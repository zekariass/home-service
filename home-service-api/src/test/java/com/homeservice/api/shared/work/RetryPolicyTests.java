package com.homeservice.api.shared.work;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class RetryPolicyTests {

	private final RetryPolicy policy = new RetryPolicy(5, Duration.ofSeconds(30), Duration.ofMinutes(5), 2.0);

	@Test
	void backoffGrowsExponentiallyUpToTheMaximum() {
		assertThat(policy.backoffAfter(1)).isEqualTo(Duration.ofSeconds(30));
		assertThat(policy.backoffAfter(2)).isEqualTo(Duration.ofSeconds(60));
		assertThat(policy.backoffAfter(3)).isEqualTo(Duration.ofSeconds(120));
		assertThat(policy.backoffAfter(4)).isEqualTo(Duration.ofSeconds(240));
		assertThat(policy.backoffAfter(5)).isEqualTo(Duration.ofMinutes(5));
		assertThat(policy.backoffAfter(1000)).isEqualTo(Duration.ofMinutes(5));
	}

	@Test
	void exhaustedAfterMaxAttempts() {
		assertThat(policy.isExhausted(4)).isFalse();
		assertThat(policy.isExhausted(5)).isTrue();
	}

	@Test
	void rejectsNonsensicalSettings() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new RetryPolicy(0, Duration.ZERO, Duration.ZERO, 1.0));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new RetryPolicy(1, Duration.ofMinutes(2), Duration.ofMinutes(1), 1.0));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new RetryPolicy(1, Duration.ZERO, Duration.ZERO, 0.5));
		assertThatIllegalArgumentException().isThrownBy(() -> policy.backoffAfter(0));
	}

}
