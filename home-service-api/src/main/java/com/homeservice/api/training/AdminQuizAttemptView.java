package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A quiz attempt as staff see it, with its answers and their correctness once SUBMITTED
 * (training.yaml AdminQuizAttempt). The void reason is free text for staff: {@link #toString}
 * leaves it out, and the answers.
 */
public record AdminQuizAttemptView(UUID id, UUID providerId, UUID moduleId, String moduleCode, int version,
		QuizAttemptStatus status, Instant issuedAt, Instant expiresAt, @Nullable Submission submission,
		@Nullable TrainingActorView voidedBy, @Nullable Instant voidedAt, @Nullable String voidReason) {

	@Override
	public String toString() {
		return "AdminQuizAttemptView[id=" + this.id + ", status=" + this.status + "]";
	}

	/** The graded submission, with the device's claims. */
	public record Submission(Instant receivedAt, String language, QuizOutcome outcome, int correctCount,
			int questionCount, int passMarkPercent, boolean countsTowardCompletion, List<Answer> answers,
			@Nullable Instant deviceStartedAt, @Nullable Instant deviceCompletedAt, @Nullable Boolean takenOffline) {

		@Override
		public String toString() {
			return "Submission[outcome=" + this.outcome + "]";
		}

	}

	/** One answer: the options chosen and whether the server graded it correct. */
	public record Answer(String questionId, List<String> optionIds, boolean correct) {
	}

	/** A page of attempts, newest first. */
	public record Page(List<AdminQuizAttemptView> items, @Nullable String nextCursor) {
	}

}
