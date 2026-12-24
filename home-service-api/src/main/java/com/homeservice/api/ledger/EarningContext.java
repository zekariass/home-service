package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * What the earning guards read: the current time, the end of the earning's hold, and the reason
 * the actor gave.
 *
 * @param now the current time, from the injected {@code Clock}
 * @param availableAt when the earning's hold ends
 * @param reason the reason given with the event, if any
 */
public record EarningContext(Instant now, Instant availableAt, @Nullable String reason) {

	public EarningContext {
		Objects.requireNonNull(now, "now");
		Objects.requireNonNull(availableAt, "availableAt");
	}

	boolean holdPeriodElapsed() {
		return !this.now.isBefore(this.availableAt);
	}

	boolean reasonGiven() {
		return this.reason != null && !this.reason.isBlank();
	}

}
