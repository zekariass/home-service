package com.homeservice.api.shared.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;

class TestClockTests {

	private final TestClock clock = new TestClock();

	@Test
	void followsSystemTimeUntilFixed() {
		assertThat(clock.instant()).isCloseTo(Instant.now(), within(5, ChronoUnit.SECONDS));
		assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
	}

	@Test
	void staysFixedAndAdvancesOnRequest() {
		Instant start = Instant.parse("2027-03-01T06:00:00Z");
		clock.fixAt(start);

		assertThat(clock.instant()).isEqualTo(start);
		assertThat(Instant.now(clock)).isEqualTo(start);
		assertThat(clock.advance(Duration.ofHours(2)).instant()).isEqualTo(start.plus(Duration.ofHours(2)));
	}

	@Test
	void canBeReleased() {
		clock.fixAt(Instant.parse("2000-01-01T00:00:00Z")).useSystemTime();

		assertThat(clock.instant()).isAfter(Instant.parse("2026-01-01T00:00:00Z"));
	}

	@Test
	void advancingAFollowingClockIsAMistake() {
		assertThatIllegalStateException().isThrownBy(() -> clock.advance(Duration.ofMinutes(1)));
	}

}
