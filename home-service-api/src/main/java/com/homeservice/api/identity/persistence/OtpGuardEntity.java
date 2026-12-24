package com.homeservice.api.identity.persistence;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * Brute-force protection for one phone number: wrong codes in the current window, across all of
 * the phone's challenges, and the lock they lead to. Rows are created by
 * {@link OtpGuardRepository#insertIfAbsent} and locked for every verification of the phone.
 */
@Entity
@Table(name = "otp_guards")
public class OtpGuardEntity extends MarketScopedEntity {

	@Column(name = "phone_number", nullable = false, updatable = false)
	private String phoneNumber;

	@Column(name = "failed_attempts", nullable = false)
	private int failedAttempts;

	@Column(name = "failure_window_started_at")
	private @Nullable Instant failureWindowStartedAt;

	@Column(name = "locked_until")
	private @Nullable Instant lockedUntil;

	/** For JPA. */
	protected OtpGuardEntity() {
		this.phoneNumber = "";
	}

	/** For unit tests; production rows come from {@link OtpGuardRepository#insertIfAbsent}. */
	public OtpGuardEntity(String phoneNumber) {
		this.phoneNumber = phoneNumber;
	}

	/** When the lock ends, if the phone is locked at {@code now}. */
	public Optional<Instant> lockedUntil(Instant now) {
		return (lockedUntil != null && now.isBefore(lockedUntil)) ? Optional.of(lockedUntil) : Optional.empty();
	}

	/**
	 * Counts a wrong code. Failures are counted in a window that starts at the first failure; when
	 * {@code maxFailures} are reached within it, the phone is locked for {@code lockoutDuration}
	 * and the count starts again.
	 * @return whether this failure locked the phone
	 */
	public boolean recordFailedAttempt(Instant now, int maxFailures, Duration window, Duration lockoutDuration) {
		if (failureWindowStartedAt == null || !now.isBefore(failureWindowStartedAt.plus(window))) {
			failedAttempts = 0;
			failureWindowStartedAt = now;
		}
		failedAttempts++;
		if (failedAttempts < maxFailures) {
			return false;
		}
		lockedUntil = now.plus(lockoutDuration);
		failedAttempts = 0;
		failureWindowStartedAt = null;
		return true;
	}

	/** A right code clears the count of wrong ones. */
	public void recordSuccess() {
		failedAttempts = 0;
		failureWindowStartedAt = null;
	}

	public int getFailedAttempts() {
		return failedAttempts;
	}

	@Override
	public String toString() {
		return "OtpGuard[id=" + getId() + ", failedAttempts=" + failedAttempts + ", lockedUntil=" + lockedUntil + "]";
	}

}
