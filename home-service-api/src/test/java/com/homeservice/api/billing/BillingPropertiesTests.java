package com.homeservice.api.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Billing settings are required and checked: there are no defaults in code. */
class BillingPropertiesTests {

	static BillingProperties with(Duration cycle, List<Duration> reminders) {
		return new BillingProperties(cycle, Duration.ofDays(7), Duration.ofHours(72), Duration.ofHours(48), reminders);
	}

	@Test
	void remindersAreOrderedEarliestFirst() {
		assertThat(with(Duration.ofDays(28), List.of(Duration.ofHours(24), Duration.ofHours(72))).reminderOffsets())
			.containsExactly(Duration.ofHours(72), Duration.ofHours(24));
	}

	@Test
	void theCycleIsWholeDays() {
		assertThat(with(Duration.ofDays(28), List.of()).planCycleDays()).isEqualTo(28);
		assertThatIllegalArgumentException().isThrownBy(() -> with(Duration.ofHours(36), List.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> with(Duration.ZERO, List.of()));
	}

	@Test
	void negativeOrRepeatedValuesAreRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> with(Duration.ofDays(28), List.of(Duration.ZERO)));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> with(Duration.ofDays(28), List.of(Duration.ofHours(24), Duration.ofHours(24))));
		assertThatIllegalArgumentException().isThrownBy(() -> new BillingProperties(Duration.ofDays(28),
				Duration.ofDays(-1), Duration.ofHours(72), Duration.ofHours(48), List.of()));
	}

}
