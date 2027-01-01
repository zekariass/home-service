package com.homeservice.api.training;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderStatus;

/**
 * A provider's training and certification record, for Admin (training.yaml
 * ProviderTrainingRecord).
 */
public record ProviderTrainingRecordView(Provider provider, List<ModuleProgress> modules,
		List<PracticalSignOffView> signOffs, List<CertificationAwardView> awards, List<SkillLevel> skills) {

	/** The provider, from the provider module. {@link #toString} leaves out the name. */
	public record Provider(UUID id, String reference, String fullName, ProviderStatus status) {

		@Override
		public String toString() {
			return "Provider[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** The provider's progress in one module they have started. */
	public record ModuleProgress(TrainingModuleRefView module, TrainingProgressStatus status, int viewedLessonCount,
			int attemptsSubmitted, int attemptsExpired, @Nullable UUID openAttemptId,
			@Nullable QuizOutcome latestOutcome, @Nullable SignOffSummary latestSignOff,
			@Nullable TrainingCompletionView completion) {
	}

	/** The latest RECORDED sign-off of a module. */
	public record SignOffSummary(UUID signOffId, SignOffOutcome outcome, LocalDate assessedOn) {
	}

	/** A skill the provider record holds and its current level, if any. */
	public record SkillLevel(String skillCode, @Nullable String certificationLevel) {
	}

}
