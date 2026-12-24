package com.homeservice.api.scheduling.agreement;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/** The settings refuse values that cannot work, so a typo stops the API at start-up. */
class SchedulingPropertiesTests {

	static final Duration DAY = Duration.ofDays(1);

	@Test
	void everySettingIsRequired() {
		assertThatNullPointerException().isThrownBy(
				() -> new SchedulingProperties(null, DAY, DAY, HolidayRule.KEEP, DAY, DAY, DAY, DAY));
		assertThatNullPointerException().isThrownBy(
				() -> new SchedulingProperties(Duration.ofDays(28), DAY, DAY, null, DAY, DAY, DAY, DAY));
	}

	@Test
	void aLockWindowAsLongAsTheHorizonIsRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> new SchedulingProperties(Duration.ofDays(2), DAY,
				Duration.ofDays(2), HolidayRule.KEEP, DAY, DAY, DAY, DAY));
	}

	@Test
	void aHolidayMoveReachOfPartDaysIsRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> new SchedulingProperties(Duration.ofDays(28), DAY, DAY,
				HolidayRule.KEEP, Duration.ofHours(12), DAY, DAY, DAY));
	}

	@Test
	void aMaximumPauseOfPartDaysIsRefused() {
		assertThatIllegalArgumentException().isThrownBy(() -> new SchedulingProperties(Duration.ofDays(28), DAY, DAY,
				HolidayRule.KEEP, DAY, Duration.ofHours(36), DAY, DAY));
	}

}
