package com.homeservice.api.scheduling.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.homeservice.api.scheduling.policy.ExtensionDecision.Refusal;

/**
 * An overtime policy: the step extensions come in and the most an occurrence can be extended by.
 * The format is documented on {@link PolicyKind#OVERTIME}.
 *
 * @param step at least {@link PolicyContent#MIN_STEP}
 * @param maximumPerOccurrence zero or a whole number of steps, at most
 * {@link PolicyContent#MAX_DURATION}
 */
record OvertimePolicy(Duration step, Duration maximumPerOccurrence) {

	OvertimePolicy {
		Objects.requireNonNull(step, "step");
		Objects.requireNonNull(maximumPerOccurrence, "maximumPerOccurrence");
	}

	/**
	 * Whether an extension of {@code requested} is allowed after {@code alreadyApproved}. A pure
	 * function of its arguments. The maximum is inclusive: reaching it exactly is allowed. A
	 * request of zero is not a multiple of the step; a request past the remaining maximum exceeds
	 * it, whether or not it is a multiple of the step. There is no "unlimited" maximum: a policy
	 * always states one (at most {@link PolicyContent#MAX_DURATION}).
	 * @throws IllegalArgumentException if either duration is negative
	 */
	ExtensionDecision evaluate(PolicyVersion policy, Duration alreadyApproved, Duration requested, Instant now) {
		if (alreadyApproved.isNegative() || requested.isNegative()) {
			throw new IllegalArgumentException("Extension durations must not be negative");
		}
		// Compared before subtracting, so a huge input cannot overflow.
		Duration remaining = (alreadyApproved.compareTo(this.maximumPerOccurrence) >= 0) ? Duration.ZERO
				: this.maximumPerOccurrence.minus(alreadyApproved);
		Refusal refusal = null;
		if (requested.isZero()) {
			refusal = Refusal.NOT_A_MULTIPLE_OF_STEP;
		}
		else if (requested.compareTo(remaining) > 0) {
			refusal = Refusal.EXCEEDS_MAXIMUM;
		}
		// The request is now at most the maximum and the step at least a minute, so this is small.
		else if (!this.step.multipliedBy(requested.dividedBy(this.step)).equals(requested)) {
			refusal = Refusal.NOT_A_MULTIPLE_OF_STEP;
		}
		return new ExtensionDecision(policy, now, alreadyApproved, requested, remaining, refusal);
	}
}
