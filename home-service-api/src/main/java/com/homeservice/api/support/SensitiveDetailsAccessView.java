package com.homeservice.api.support;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * One entry of the access log (support.yaml SensitiveDetailsAccessEntry). IDs and codes only.
 */
public record SensitiveDetailsAccessView(UUID id, Instant occurredAt, String accessorType, UUID accessorId,
		String basisKind, @Nullable String basisPermission, @Nullable UUID basisAssignmentId, UUID customerId,
		String recordType, UUID recordId, List<String> sections, String classification, String purpose,
		String operationId, String outcome, String correlationId) {

	/** A page of entries, with the cursor of the next one when there is more. */
	public record Page(List<SensitiveDetailsAccessView> items, @Nullable String nextCursor) {

	}

	/**
	 * The filters of a read (IDs, codes and instants only).
	 * @param from the earliest {@code occurredAt}, inclusive; default {@code to} minus 31 days
	 * @param to the latest, exclusive; default now
	 */
	public record Filter(@Nullable UUID customerId, @Nullable UUID accessorId, @Nullable String recordType,
			@Nullable UUID recordId, @Nullable String purpose, @Nullable String outcome, @Nullable Instant from,
			@Nullable Instant to) {

	}

}
