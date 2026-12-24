package com.homeservice.api.scheduling.policy;

import java.time.Instant;
import java.util.Objects;

/**
 * By when operations must have found a placement's replacement under a
 * {@link PolicyKind#REPLACEMENT} policy (Design §4.2): the replacement guarantee.
 *
 * @param policy the version used
 * @param coverEndedAt when the provider left or was removed
 * @param deadline {@code coverEndedAt} plus the policy's {@code replacementWithin}
 */
public record ReplacementDeadline(PolicyVersion policy, Instant coverEndedAt, Instant deadline) {

	public ReplacementDeadline {
		Objects.requireNonNull(policy, "policy");
		Objects.requireNonNull(coverEndedAt, "coverEndedAt");
		Objects.requireNonNull(deadline, "deadline");
	}

}
