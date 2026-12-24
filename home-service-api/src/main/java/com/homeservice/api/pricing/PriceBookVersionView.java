package com.homeservice.api.pricing;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersionRef;

import tools.jackson.databind.JsonNode;

/**
 * A price book version as Admin sees it.
 *
 * @param serviceCode the service it prices
 * @param ref the version
 * @param versionId the version's ID
 * @param status where it is in its lifecycle
 * @param revision the draft revision, for optimistic locking of edits
 * @param effectiveFrom from when it is in effect, once published
 * @param contentHash the SHA-256 hash of its canonical content
 * @param content the price book, in the format of {@code PriceBookReader}
 */
public record PriceBookVersionView(String serviceCode, ConfigVersionRef ref, UUID versionId, Status status,
		long revision, @Nullable Instant effectiveFrom, String contentHash, JsonNode content) {

	public PriceBookVersionView {
		Objects.requireNonNull(serviceCode, "serviceCode");
		Objects.requireNonNull(ref, "ref");
		Objects.requireNonNull(versionId, "versionId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(contentHash, "contentHash");
		content = content.deepCopy();
	}

	@Override
	public JsonNode content() {
		return content.deepCopy();
	}

	/** The version and its content hash, as a price records it. */
	public PriceBookVersion version() {
		return new PriceBookVersion(ref, contentHash);
	}

	@Override
	public String toString() {
		return "PriceBookVersionView[ref=" + ref + ", status=" + status + ", revision=" + revision + "]";
	}

}
