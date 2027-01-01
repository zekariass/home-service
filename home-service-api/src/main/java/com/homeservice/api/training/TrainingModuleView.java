package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A module with its draft (with answer keys), its published versions (newest first), its content
 * files and the certification path levels that require it, for the library editor (training.yaml
 * AdminTrainingModule). Staff only.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TrainingModuleView(UUID id, String code, TrainingModuleStatus status, long lockVersion,
		TrainingModuleContent draft, boolean draftChangedSincePublication, @Nullable Integer currentVersion,
		List<VersionSummary> versions, List<TrainingContentFileView> files, List<CertificationLevelRef> requiredBy,
		@Nullable Instant retiredAt, @Nullable TrainingActorView retiredBy, @Nullable String retirementReason,
		Instant createdAt, Instant updatedAt) {

	/** A published version in the module's list (training.yaml TrainingModuleVersionSummary). */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record VersionSummary(int version, Instant publishedAt, TrainingActorView publishedBy,
			List<String> reviewedLanguages, @Nullable String note) {
	}

	@Override
	public String toString() {
		return "TrainingModuleView[id=" + this.id + ", status=" + this.status + "]";
	}

}
