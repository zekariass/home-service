package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A leave request as staff see it (provider.yaml AdminLeaveRequest). The provider app shows less:
 * never {@code decidedBy}, {@code requestedBy} or {@code decisionNote}. Free text is never logged;
 * {@link #toString()} leaves it out.
 */
public record LeaveRequestView(UUID id, UUID providerId, String providerReference, LocalDate startsOn,
		LocalDate endsOn, LeaveRequestStatus status, @Nullable String note, ProviderActor requestedBy,
		Instant requestedAt, @Nullable ProviderActor decidedBy, @Nullable Instant decidedAt,
		@Nullable String decisionNote, @Nullable String messageToProvider, long lockVersion) {

	@Override
	public String toString() {
		return "LeaveRequestView[id=" + this.id + ", status=" + this.status + "]";
	}

}
