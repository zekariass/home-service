package com.homeservice.api.fulfilment;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A visit alert as staff see it (fulfilment.yaml AdminVisitAlert).
 * @param resolvedByStaffId null when the system resolved it
 * @param note the resolving note, free text: never log it
 * @param lockVersion the alert's version
 */
public record VisitAlertView(UUID id, UUID occurrenceId, VisitAlertKind kind, VisitAlertStatus status, Instant raisedAt,
		@Nullable Instant acknowledgedAt, @Nullable UUID acknowledgedByStaffId, @Nullable Instant resolvedAt,
		@Nullable UUID resolvedByStaffId, @Nullable VisitAlertOutcome outcome, @Nullable String note,
		long lockVersion) {

	@Override
	public String toString() {
		return "VisitAlertView[id=" + this.id + ", kind=" + this.kind + ", status=" + this.status + "]";
	}

}
