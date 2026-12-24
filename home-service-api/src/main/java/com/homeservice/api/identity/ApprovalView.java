package com.homeservice.api.identity;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * An approval request as the published API returns it.
 * @param makerId the staff user who requested it
 * @param checkerId the staff user who decided it, or {@code null} while pending
 */
public record ApprovalView(UUID id, String action, String subjectType, UUID subjectId, String summary,
		Permission requiredPermission, ApprovalStatus status, UUID makerId, Instant requestedAt,
		@Nullable UUID checkerId, @Nullable Instant decidedAt, @Nullable String decisionReason) {

}
