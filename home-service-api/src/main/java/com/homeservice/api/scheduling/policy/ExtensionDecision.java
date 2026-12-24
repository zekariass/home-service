package com.homeservice.api.scheduling.policy;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Whether an {@link PolicyKind#OVERTIME} policy allows a requested extension of an occurrence
 * (Design §6.6). An allowed extension still needs the customer's approval, and its price comes
 * from the pricing rules.
 *
 * @param policy the version used
 * @param evaluatedAt when it was evaluated (now, from the clock)
 * @param alreadyApproved the extensions already approved for the occurrence
 * @param requested the extension asked for
 * @param remaining how much more extension the policy allows before this request
 * @param refusal why the request is refused, or {@code null} if it is allowed
 */
public record ExtensionDecision(PolicyVersion policy, Instant evaluatedAt, Duration alreadyApproved,
		Duration requested, Duration remaining, @Nullable Refusal refusal) {

	public ExtensionDecision {
		Objects.requireNonNull(policy, "policy");
		Objects.requireNonNull(evaluatedAt, "evaluatedAt");
		Objects.requireNonNull(alreadyApproved, "alreadyApproved");
		Objects.requireNonNull(requested, "requested");
		Objects.requireNonNull(remaining, "remaining");
	}

	/** Whether the policy allows the extension. */
	public boolean allowed() {
		return this.refusal == null;
	}

	/** Why an extension is refused. */
	public enum Refusal {

		/** The request is not a positive multiple of the policy's step. */
		NOT_A_MULTIPLE_OF_STEP,

		/** The request would take the occurrence's extensions past the policy's maximum. */
		EXCEEDS_MAXIMUM

	}

}
