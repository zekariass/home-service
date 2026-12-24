package com.homeservice.api.identity.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** Wrong codes for one phone, across its challenges, lock it for the lockout duration. */
class OtpGuardEntityTests {

	static final Instant T0 = Instant.parse("2026-12-24T09:00:00Z");

	static final Duration WINDOW = Duration.ofMinutes(60);

	static final Duration LOCKOUT = Duration.ofMinutes(30);

	private final OtpGuardEntity guard = new OtpGuardEntity("+251900000199");

	@Test
	void theMaximumNumberOfFailuresWithinTheWindowLocksThePhone() {
		for (int i = 1; i < 3; i++) {
			assertThat(guard.recordFailedAttempt(T0.plusSeconds(i), 3, WINDOW, LOCKOUT)).isFalse();
			assertThat(guard.lockedUntil(T0.plusSeconds(i))).isEmpty();
		}

		assertThat(guard.recordFailedAttempt(T0.plusSeconds(3), 3, WINDOW, LOCKOUT)).isTrue();

		Instant lockEnds = T0.plusSeconds(3).plus(LOCKOUT);
		assertThat(guard.lockedUntil(T0.plusSeconds(4))).contains(lockEnds);
		assertThat(guard.lockedUntil(lockEnds.minusMillis(1))).contains(lockEnds);
		assertThat(guard.lockedUntil(lockEnds)).isEmpty();
		assertThat(guard.getFailedAttempts()).isZero();
	}

	@Test
	void failuresOutsideTheWindowStartANewCount() {
		guard.recordFailedAttempt(T0, 3, WINDOW, LOCKOUT);
		guard.recordFailedAttempt(T0.plusSeconds(1), 3, WINDOW, LOCKOUT);

		assertThat(guard.recordFailedAttempt(T0.plus(WINDOW), 3, WINDOW, LOCKOUT)).isFalse();
		assertThat(guard.getFailedAttempts()).isEqualTo(1);
		assertThat(guard.lockedUntil(T0.plus(WINDOW))).isEmpty();
	}

	@Test
	void aRightCodeClearsTheCountButNotALock() {
		guard.recordFailedAttempt(T0, 3, WINDOW, LOCKOUT);
		guard.recordFailedAttempt(T0.plusSeconds(1), 3, WINDOW, LOCKOUT);
		guard.recordSuccess();

		assertThat(guard.getFailedAttempts()).isZero();
		assertThat(guard.recordFailedAttempt(T0.plusSeconds(2), 3, WINDOW, LOCKOUT)).isFalse();

		guard.recordFailedAttempt(T0.plusSeconds(3), 3, WINDOW, LOCKOUT);
		guard.recordFailedAttempt(T0.plusSeconds(4), 3, WINDOW, LOCKOUT);
		guard.recordSuccess();
		assertThat(guard.lockedUntil(T0.plusSeconds(5))).isPresent();
	}

	@Test
	void theTextFormHasNoPhoneNumber() {
		assertThat(guard.toString()).doesNotContain("900000199");
	}

}
