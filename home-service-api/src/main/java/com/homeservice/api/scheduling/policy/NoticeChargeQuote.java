package com.homeservice.api.scheduling.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * What cancelling or rescheduling an occurrence costs at a given time, under a
 * {@link PolicyKind#CANCELLATION} or {@link PolicyKind#RESCHEDULING} policy.
 *
 * @param policy the version used
 * @param evaluatedAt the time it was evaluated for (now, from the clock)
 * @param occurrenceStart when the occurrence starts
 * @param notice the elapsed time from {@code evaluatedAt} to {@code occurrenceStart}; negative
 * once the start has passed
 * @param tierMinNotice the {@code minNotice} of the tier that applied, or {@code null} if the
 * start had passed and the {@code afterStart} rule applied
 * @param outcome free, a fee, or not allowed
 * @param fee the fee at the currency's precision: zero when free, {@code null} when not allowed
 * @param providerCompensated whether the assigned provider is owed their late-cancellation share
 * (its amount comes from the pay rules, P0.24)
 */
public record NoticeChargeQuote(PolicyVersion policy, Instant evaluatedAt, Instant occurrenceStart, Duration notice,
		@Nullable Duration tierMinNotice, ChargeOutcome outcome, @Nullable Money fee, boolean providerCompensated) {

	public NoticeChargeQuote {
		Objects.requireNonNull(policy, "policy");
		Objects.requireNonNull(evaluatedAt, "evaluatedAt");
		Objects.requireNonNull(occurrenceStart, "occurrenceStart");
		Objects.requireNonNull(notice, "notice");
		Objects.requireNonNull(outcome, "outcome");
		if ((fee == null) != (outcome == ChargeOutcome.NOT_ALLOWED)) {
			throw new IllegalArgumentException("A fee is given exactly when the action is allowed");
		}
	}

	/** Whether the start had passed, so the {@code afterStart} rule applied. */
	public boolean afterStart() {
		return this.tierMinNotice == null;
	}

}
