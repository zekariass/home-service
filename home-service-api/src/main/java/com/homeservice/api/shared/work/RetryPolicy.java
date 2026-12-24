package com.homeservice.api.shared.work;

import java.time.Duration;

/**
 * How often a failing work item is retried, and how long to wait between attempts: exponential
 * backoff from {@code initialBackoff}, multiplied by {@code multiplier} after each failure and
 * capped at {@code maxBackoff}. After {@code maxAttempts} failed attempts the item is dead.
 *
 * @param maxAttempts attempts in total, including the first; at least 1
 * @param initialBackoff wait after the first failed attempt
 * @param maxBackoff longest wait between attempts
 * @param multiplier growth of the wait per failed attempt; at least 1
 */
public record RetryPolicy(int maxAttempts, Duration initialBackoff, Duration maxBackoff, double multiplier) {

	public RetryPolicy {
		if (maxAttempts < 1) {
			throw new IllegalArgumentException("maxAttempts must be at least 1");
		}
		if (initialBackoff.isNegative() || maxBackoff.isNegative()) {
			throw new IllegalArgumentException("backoff must not be negative");
		}
		if (maxBackoff.compareTo(initialBackoff) < 0) {
			throw new IllegalArgumentException("maxBackoff must not be shorter than initialBackoff");
		}
		if (multiplier < 1.0) {
			throw new IllegalArgumentException("multiplier must be at least 1");
		}
	}

	/** Whether an item that has failed {@code failedAttempts} times must not be tried again. */
	public boolean isExhausted(int failedAttempts) {
		return failedAttempts >= maxAttempts;
	}

	/** How long to wait before the next attempt, after {@code failedAttempts} (1 or more) failures. */
	public Duration backoffAfter(int failedAttempts) {
		if (failedAttempts < 1) {
			throw new IllegalArgumentException("failedAttempts must be at least 1");
		}
		double millis = initialBackoff.toMillis() * Math.pow(multiplier, failedAttempts - 1);
		if (millis >= maxBackoff.toMillis()) {
			return maxBackoff;
		}
		return Duration.ofMillis((long) millis);
	}

}
