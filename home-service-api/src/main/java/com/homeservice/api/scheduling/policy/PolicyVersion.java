package com.homeservice.api.scheduling.policy;

import java.util.Objects;

import com.homeservice.api.administration.versioning.ConfigVersionRef;

/**
 * The policy version a result was evaluated with. A record that applies a policy (an agreement, a
 * change request, a fee invoice) stores {@link #ref()}; the content hash shows, years later, that
 * the content has not changed since.
 *
 * @param ref the version, for example {@code scheduling.cancellation-policy / cleaning.deep / 3}
 * @param contentHash the SHA-256 of the version's canonical content
 */
public record PolicyVersion(ConfigVersionRef ref, String contentHash) {

	public PolicyVersion {
		Objects.requireNonNull(ref, "ref");
		Objects.requireNonNull(contentHash, "contentHash");
	}

}
