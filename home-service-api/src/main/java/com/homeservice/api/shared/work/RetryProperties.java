package com.homeservice.api.shared.work;

import java.time.Duration;

/**
 * Configuration-property form of a {@link RetryPolicy}, nested in the timer and inbox
 * properties. The defaults are illustrative engineering values, not business rules; each
 * deployment tunes them.
 */
public class RetryProperties {

	/** Attempts in total, including the first, before the item is marked dead. Illustrative. */
	private int maxAttempts = 10;

	/** Wait after the first failed attempt. Illustrative. */
	private Duration initialBackoff = Duration.ofSeconds(30);

	/** Longest wait between attempts. Illustrative. */
	private Duration maxBackoff = Duration.ofHours(1);

	/** Growth of the wait per failed attempt. Illustrative. */
	private double multiplier = 2.0;

	public RetryPolicy toPolicy() {
		return new RetryPolicy(maxAttempts, initialBackoff, maxBackoff, multiplier);
	}

	public int getMaxAttempts() {
		return maxAttempts;
	}

	public void setMaxAttempts(int maxAttempts) {
		this.maxAttempts = maxAttempts;
	}

	public Duration getInitialBackoff() {
		return initialBackoff;
	}

	public void setInitialBackoff(Duration initialBackoff) {
		this.initialBackoff = initialBackoff;
	}

	public Duration getMaxBackoff() {
		return maxBackoff;
	}

	public void setMaxBackoff(Duration maxBackoff) {
		this.maxBackoff = maxBackoff;
	}

	public double getMultiplier() {
		return multiplier;
	}

	public void setMultiplier(double multiplier) {
		this.multiplier = multiplier;
	}

}
