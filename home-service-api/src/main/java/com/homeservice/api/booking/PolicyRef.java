package com.homeservice.api.booking;

import java.util.Objects;

import com.homeservice.api.scheduling.policy.PolicyKind;

/**
 * A policy version in force for an offer version when it was priced (Design §5.6), which the
 * agreement must hold too.
 *
 * @param kind the policy's kind
 * @param key the key it is configured under
 * @param version its version number
 * @param contentHash the hash of its content
 */
public record PolicyRef(PolicyKind kind, String key, int version, String contentHash) {

	public PolicyRef {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(contentHash, "contentHash");
	}

}
