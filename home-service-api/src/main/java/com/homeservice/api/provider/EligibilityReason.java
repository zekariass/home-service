package com.homeservice.api.provider;

import org.jspecify.annotations.Nullable;

/**
 * Why a provider is not eligible for a service: for CHECK_NOT_SATISFIED, which check (left out
 * for a vetting check the caller may not see), and for the category reasons, the category.
 */
public record EligibilityReason(EligibilityReasonCode code, @Nullable PipelineStage stage,
		@Nullable String categoryCode) {
}
