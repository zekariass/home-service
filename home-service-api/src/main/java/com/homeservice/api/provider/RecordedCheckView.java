package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

/**
 * A check's standing for backend callers (support.yaml CLEARANCE, PROVIDER_CHECK items): whether it
 * is satisfied now ({@link CheckView}'s rule), and when its latest outcome was recorded, for a
 * re-verification interval. Names a vetting check: never send it to a client as it is.
 * @param recordedAt when the latest outcome was recorded; null when the stage has none
 * @param validUntil the outcome's own last valid day, if any
 */
public record RecordedCheckView(PipelineStage stage, boolean satisfied, @Nullable Instant recordedAt,
		@Nullable LocalDate validUntil) {
}
