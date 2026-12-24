package com.homeservice.api.scheduling.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.homeservice.api.scheduling.policy.ExtensionDecision.Refusal;

/**
 * An overtime policy: the step extensions come in and the most an occurrence can be extended by.
 * The format is documented on {@link PolicyKind#OVERTIME}.
 *
 * @param step a positive duration
 * @param maximumPerOccurrence zero or more
 */
record OvertimePolicy(Duration step, Duration maximumPerOccurrence) {

	OvertimePolicy {
		Objects.requireNonNull(step, "step");
		Objects.requireNonNull(maximumPerOccurrence, "maximumPerOccurrence");
	}

	/**
	 * Whether an extension of {@code requested} is allowed after {@code alreadyApproved}. A pure
	 * function of its arguments. The maximum is inclusive: reaching it exactly is allowed.
	 * @throws IllegalArgumentException if either duration is negative
	 */
	ExtensionDecision evaluate(PolicyVersion policy, Duration alreadyApproved, Duration requested, Instant now) {
		if (alreadyApproved.isNegative() || requested.isNegative()) {
			throw new IllegalArgumentException("Extension durations must not be negative");
		}
		Duration remaining = this.maximumPerOccurrence.minus(alreadyApproved);
		if (remaining.isNegative()) {
			remaining = Duration.ZERO;
		}
		Refusal refusal = null;
		if (requested.isZero() || !this.step.multipliedBy(requested.dividedBy(this.step)).equals(requested)) {
			refusal = Refusal.NOT_A_MULTIPLE_OF_STEP;
		}
		else if (requested.compareTo(remaining) > 0) {
			refusal = Refusal.EXCEEDS_MAXIMUM;
		}
		return new ExtensionDecision(policy, now, alreadyApproved, requested, remaining, refusal);
	}

}
