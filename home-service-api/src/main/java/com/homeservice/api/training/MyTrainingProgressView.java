package com.homeservice.api.training;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The signed-in provider's progress in a module (training.yaml MyTrainingProgress): lessons viewed
 * in any version, the quiz's state (absent for a module without a quiz), the latest practical
 * sign-off and the completion.
 * @param refresherDue true when a level the completion earned has EXPIRED and the module can be
 * taken again (Q6); null otherwise
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyTrainingProgressView(UUID moduleId, TrainingProgressStatus status, List<String> viewedLessonIds,
		@Nullable QuizProgress quiz, @Nullable SignOffSummary latestSignOff, @Nullable Instant completedAt,
		@Nullable Boolean refresherDue) {

	/**
	 * The quiz, for the progress screen. Never how many answers were correct (Q9).
	 * @param passed whether a counted, not voided attempt has PASSED
	 * @param attemptsSubmitted SUBMITTED, not VOIDED attempts, every version (Q3)
	 * @param attemptsRemaining attempts left before the retake wait, 0 while it runs; null while there
	 * is no limit
	 * @param nextAttemptAvailableAt when the retake wait ends, while it runs
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record QuizProgress(boolean passed, int attemptsSubmitted, @Nullable QuizOutcome latestOutcome,
			@Nullable OpenAttempt openAttempt, @Nullable Integer attemptsRemaining,
			@Nullable Instant nextAttemptAvailableAt) {
	}

	/** The provider's ISSUED attempt of the module. */
	public record OpenAttempt(UUID attemptId, int version, Instant expiresAt) {
	}

	/** A practical sign-off as the provider sees it: the outcome and the day, nothing else. */
	public record SignOffSummary(SignOffOutcome outcome, LocalDate assessedOn) {
	}

}
