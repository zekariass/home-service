package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * What the earning guards read: the current time, the end of the earning's hold, the reason the
 * actor gave, and whether anything stops the earning from moving on.
 *
 * @param now the current time, from the injected {@code Clock}
 * @param availableAt when the earning's hold ends
 * @param reason the reason given with the event, if any
 * @param held whether a hold (staff or by another module's record) or a reversal request waiting
 * for approval stops the earning (ledger.yaml, HOLDS)
 */
public record EarningContext(Instant now, Instant availableAt, @Nullable String reason, boolean held) {

	public EarningContext {
		Objects.requireNonNull(now, "now");
		Objects.requireNonNull(availableAt, "availableAt");
	}

	/** A context for an earning that nothing holds. */
	public EarningContext(Instant now, Instant availableAt, @Nullable String reason) {
		this(now, availableAt, reason, false);
	}

	boolean holdPeriodElapsed() {
		return !this.now.isBefore(this.availableAt);
	}

	boolean notHeld() {
		return !this.held;
	}

	boolean reasonGiven() {
		return this.reason != null && !this.reason.isBlank();
	}

}
