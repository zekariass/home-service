package com.homeservice.api.ledger.payrules;

import java.util.Objects;

import com.homeservice.api.administration.versioning.ConfigVersionRef;

/**
 * The pay-book version an evaluation used, for the record that stores it: a job offer or an
 * agreement stores the {@link #ref()} to evaluate the same version later, and an earning records
 * it as its pay-rule version (Design §10.8).
 *
 * @param ref the version, for example {@code ledger.pay-book/standard/3}
 * @param contentHash the SHA-256 hash of the version's content, which proves exactly which rules
 * were used
 */
public record PayBookVersion(ConfigVersionRef ref, String contentHash) {

	public PayBookVersion {
		Objects.requireNonNull(ref, "ref");
		Objects.requireNonNull(contentHash, "contentHash");
	}

}
