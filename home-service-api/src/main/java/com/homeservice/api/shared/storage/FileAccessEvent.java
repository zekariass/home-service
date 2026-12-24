package com.homeservice.api.shared.storage;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One request for a download URL of a sensitive or child-or-elderly file (Design §12.2: "every
 * access is logged"). It holds IDs and codes only, never personal data or the URL itself.
 *
 * @param fileId the file
 * @param marketId the file's market
 * @param purpose the file's purpose
 * @param classification the file's classification
 * @param owner the record the file belongs to
 * @param actingAs the record the requester acted as
 * @param outcome whether a URL was issued
 * @param occurredAt when the request was decided
 * @param urlExpiresAt when the issued URL expires; {@code null} when denied
 */
public record FileAccessEvent(UUID fileId, UUID marketId, FilePurpose purpose, FileClassification classification,
		OwnerReference owner, OwnerReference actingAs, Outcome outcome, Instant occurredAt,
		@Nullable Instant urlExpiresAt) {

	/** Whether a download URL was issued. */
	public enum Outcome {

		GRANTED, DENIED

	}

}
