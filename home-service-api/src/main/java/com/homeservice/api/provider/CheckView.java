package com.homeservice.api.provider;

import java.time.LocalDate;

import org.jspecify.annotations.Nullable;

/**
 * Whether a check the market's requirement sets name is satisfied now: its latest outcome is
 * PASSED, its {@code validUntil} (if any) is today or later in the market, and its document is not
 * revoked. Never says why a check is not satisfied.
 */
public record CheckView(PipelineStage stage, boolean satisfied, @Nullable LocalDate validUntil) {
}
