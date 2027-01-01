package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A practical sign-off as staff see it (training.yaml PracticalSignOff). The note and the void
 * reason are free text for staff: {@link #toString} leaves them out.
 */
public record PracticalSignOffView(UUID id, UUID providerId, UUID moduleId, String moduleCode, int moduleVersion,
		SignOffOutcome outcome, LocalDate assessedOn, TrainingActorView trainer, Instant recordedAt,
		@Nullable String note, PracticalSignOffStatus status, @Nullable TrainingActorView voidedBy,
		@Nullable Instant voidedAt, @Nullable String voidReason) {

	@Override
	public String toString() {
		return "PracticalSignOffView[id=" + this.id + ", outcome=" + this.outcome + ", status=" + this.status + "]";
	}

}
