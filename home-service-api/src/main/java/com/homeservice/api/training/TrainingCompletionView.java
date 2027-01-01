package com.homeservice.api.training;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A provider's completion of a module, and what it rests on (training.yaml TrainingCompletion).
 * @param attemptId the PASSED attempt; null for a module without a quiz
 */
public record TrainingCompletionView(UUID id, UUID providerId, UUID moduleId, String moduleCode,
		TrainingCompletionStatus status, Instant completedAt, @Nullable UUID attemptId,
		@Nullable Instant withdrawnAt, @Nullable UUID signOffId) {
}
