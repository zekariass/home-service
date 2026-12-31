package com.homeservice.api.training;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A published version exactly as published, with its answer keys and the pass mark fixed into it
 * (absent without a quiz) (training.yaml AdminTrainingModuleVersion). Staff only.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingModuleVersionView(UUID moduleId, String code, int version, Instant publishedAt,
		TrainingActorView publishedBy, @Nullable Integer passMarkPercent, TrainingModuleContent content) {
}
