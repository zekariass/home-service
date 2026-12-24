package com.homeservice.api.pricing;

import java.util.Objects;

import com.homeservice.api.administration.versioning.ConfigVersionRef;

/**
 * The price book version a price was calculated with: what an offer or agreement stores next to
 * its price snapshot (Design §5.6), with the hash of the exact content.
 *
 * @param ref the version, for example {@code pricing.price-book / house-cleaning / 3}
 * @param contentHash the SHA-256 hash of its canonical content
 */
public record PriceBookVersion(ConfigVersionRef ref, String contentHash) {

	public PriceBookVersion {
		Objects.requireNonNull(ref, "ref");
		Objects.requireNonNull(contentHash, "contentHash");
	}

}
