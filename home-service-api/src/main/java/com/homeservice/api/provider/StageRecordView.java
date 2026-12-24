package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** The latest outcome of a pipeline stage, as staff see it. The note is internal. */
public record StageRecordView(PipelineStage stage, StageOutcome outcome, ProviderActor recordedBy, Instant recordedAt,
		@Nullable UUID documentId, @Nullable LocalDate validUntil, @Nullable String note) {
}
