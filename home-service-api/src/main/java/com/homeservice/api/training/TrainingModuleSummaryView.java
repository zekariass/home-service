package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A module in the library (training.yaml AdminTrainingModuleSummary): {@code names},
 * {@code categoryCodes} and {@code languages} are the current version's, or the draft's before the
 * first publication.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingModuleSummaryView(UUID id, String code, TrainingModuleStatus status, List<TrainingText> names,
		List<String> categoryCodes, List<String> languages, boolean practicalSignOffRequired, boolean hasQuiz,
		@Nullable Integer currentVersion, @Nullable Instant publishedAt, boolean draftChangedSincePublication,
		Instant updatedAt) {
}
