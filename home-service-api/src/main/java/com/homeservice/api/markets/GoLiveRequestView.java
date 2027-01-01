package com.homeservice.api.markets;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** A go-live request (markets.yaml AdminGoLiveRequest), without the caller-specific flag. */
public record GoLiveRequestView(UUID id, UUID marketId, String marketCode, Status status, long lockVersion,
		UUID requestedBy, Instant requestedAt, @Nullable String note, String packFingerprint, @Nullable UUID decidedBy,
		@Nullable Instant decidedAt, @Nullable String decisionReason, @Nullable UUID withdrawnBy,
		@Nullable Instant withdrawnAt, @Nullable String withdrawalReason) {

	public enum Status {

		PENDING, APPROVED, REJECTED, WITHDRAWN

	}

}
