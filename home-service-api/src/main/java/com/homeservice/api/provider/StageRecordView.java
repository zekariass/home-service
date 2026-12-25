package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The latest outcome of a pipeline stage, as staff see it. The note is internal, and
 * {@link #toString} leaves it out.
 */
public record StageRecordView(PipelineStage stage, StageOutcome outcome, ProviderActor recordedBy, Instant recordedAt,
		@Nullable UUID documentId, @Nullable LocalDate validUntil, @Nullable String note) {

	@Override
	public String toString() {
		return "StageRecordView[stage=" + this.stage + ", outcome=" + this.outcome + ", recordedBy=" + this.recordedBy
				+ ", recordedAt=" + this.recordedAt + ", documentId=" + this.documentId + ", validUntil="
				+ this.validUntil + ", note=" + ((this.note == null) ? "null" : "<redacted>") + "]";
	}

}
