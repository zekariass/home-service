package com.homeservice.api.scheduling.policy;

import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * What a replacement the customer asks for costs under a {@link PolicyKind#REPLACEMENT} policy
 * (Design §4.2).
 *
 * @param policy the version used
 * @param evaluatedAt when it was evaluated (now, from the clock)
 * @param trialEndsAt when the placement's trial ends (exclusive)
 * @param withinTrial whether the request falls before {@code trialEndsAt}, which makes it free
 * @param outcome free, a fee, or not allowed
 * @param fee the fee at the currency's precision: zero when free, {@code null} when not allowed
 */
public record ReplacementQuote(PolicyVersion policy, Instant evaluatedAt, Instant trialEndsAt, boolean withinTrial,
		ChargeOutcome outcome, @Nullable Money fee) {

	public ReplacementQuote {
		Objects.requireNonNull(policy, "policy");
		Objects.requireNonNull(evaluatedAt, "evaluatedAt");
		Objects.requireNonNull(trialEndsAt, "trialEndsAt");
		Objects.requireNonNull(outcome, "outcome");
		if ((fee == null) != (outcome == ChargeOutcome.NOT_ALLOWED)) {
			throw new IllegalArgumentException("A fee is given exactly when the replacement is allowed");
		}
	}

}
