package com.homeservice.api.training.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.training.QuizSubmission;
import com.homeservice.api.training.SignOffOutcome;
import com.homeservice.api.training.TrainingModuleContent;
import com.homeservice.api.training.TrainingText;
import com.homeservice.api.training.ViewedLesson;

/** The request bodies of training.yaml. Limits are the contract's; rules on stored data are the services'. */
final class TrainingRequests {

	static final String CODE = "^[a-z][a-z0-9]*(-[a-z0-9]+)*$";

	static final String ITEM_ID = "^[a-z][a-z0-9-]{0,39}$";

	static final String LANGUAGE = "^[a-z]{2,3}$";

	private TrainingRequests() {
	}

	/** training.yaml TrainingModuleCreateInput. */
	record TrainingModuleCreateInput(@NotNull @Size(max = 60) @Pattern(regexp = CODE) String code,
			@NotNull List<@Valid @NotNull TrainingText> names, @NotNull List<@NotNull @Pattern(regexp = CODE) String> categoryCodes,
			@NotNull Boolean practicalSignOffRequired) {
	}

	/** training.yaml TrainingModuleDraftInput. */
	record TrainingModuleDraftInput(@NotNull @Min(0) Long lockVersion, @NotNull @Valid TrainingModuleContent content) {
	}

	/** training.yaml TrainingModulePublicationInput. The note stays on the version, never in a log. */
	record TrainingModulePublicationInput(@NotNull @Min(0) Long lockVersion, @Nullable @Size(min = 1, max = 500) String note,
			@Nullable List<@NotNull @Pattern(regexp = LANGUAGE) String> reviewedLanguages) {

		@Override
		public String toString() {
			return "TrainingModulePublicationInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** training.yaml TrainingModuleRetirementInput. The reason stays on the module, never in a log. */
	record TrainingModuleRetirementInput(@NotNull @Min(0) Long lockVersion, @NotNull @Size(min = 1, max = 500) String reason) {

		@Override
		public String toString() {
			return "TrainingModuleRetirementInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** training.yaml MyTrainingDownloadInput. */
	record MyTrainingDownloadInput(@NotNull @Min(1) Integer version, @NotNull @Pattern(regexp = LANGUAGE) String language) {
	}

	/** training.yaml MyLessonView. {@code viewedAt} is the device's claim. */
	record MyLessonView(@NotNull @Pattern(regexp = ITEM_ID) String lessonId, @Nullable Instant viewedAt) {

		ViewedLesson toViewedLesson() {
			return new ViewedLesson(this.lessonId, this.viewedAt);
		}

	}

	/** training.yaml MyLessonViewsInput. */
	record MyLessonViewsInput(@NotNull @Min(1) Integer version,
			@NotNull @Size(min = 1, max = 50) List<@Valid @NotNull MyLessonView> lessons) {
	}

	/** training.yaml MyQuizAttemptInput. */
	record MyQuizAttemptInput(@NotNull @Min(1) Integer version) {
	}

	/** training.yaml QuizAnswerInput. Personal data about a worker: never logged. */
	record QuizAnswerInput(@NotNull @Pattern(regexp = ITEM_ID) String questionId,
			@NotNull @Size(min = 1, max = 8) List<@NotNull @Pattern(regexp = ITEM_ID) String> optionIds) {

		@Override
		public String toString() {
			return "QuizAnswerInput[questionId=" + this.questionId + "]";
		}

	}

	/**
	 * training.yaml MyQuizSubmissionInput: the chosen options, no score. The times and
	 * {@code takenOffline} are the device's claims. Personal data about a worker: never logged.
	 */
	record MyQuizSubmissionInput(@NotNull @Pattern(regexp = LANGUAGE) String language,
			@NotNull @Size(min = 1, max = 100) List<@Valid @NotNull QuizAnswerInput> answers, @Nullable Instant startedAt,
			@Nullable Instant completedAt, @Nullable Boolean takenOffline) {

		QuizSubmission toSubmission() {
			return new QuizSubmission(this.language,
					this.answers.stream()
						.map(answer -> new QuizSubmission.Answer(answer.questionId(), answer.optionIds()))
						.toList(),
					this.startedAt, this.completedAt, this.takenOffline);
		}

		@Override
		public String toString() {
			return "MyQuizSubmissionInput[answers=" + this.answers.size() + "]";
		}

	}

	/** training.yaml CertificationPathLevelInput. */
	record CertificationPathLevelInputBody(@NotNull @Pattern(regexp = CODE) String levelCode,
			@NotNull @Size(max = 20) List<@NotNull UUID> requiredModuleIds,
			@Nullable @Min(1) @Max(120) Integer validForMonths) {
	}

	/** training.yaml CertificationPathInput. The note stays on the path, never in a log. */
	record CertificationPathInput(@NotNull @Min(0) Long lockVersion,
			@NotNull List<@Valid @NotNull CertificationPathLevelInputBody> levels,
			@Nullable @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "CertificationPathInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** training.yaml TrainingReasonInput. The reason stays on the record, never in a log. */
	/** training.yaml PracticalSignOffInput. The note is free text for staff. */
	record PracticalSignOffInput(@NotNull UUID moduleId, @NotNull SignOffOutcome outcome,
			@NotNull java.time.LocalDate assessedOn, @Nullable @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "PracticalSignOffInput[moduleId=" + this.moduleId + ", outcome=" + this.outcome + "]";
		}

	}

	record TrainingReasonInput(@NotNull @Size(min = 1, max = 500) String reason) {

		@Override
		public String toString() {
			return "TrainingReasonInput[]";
		}

	}

}
