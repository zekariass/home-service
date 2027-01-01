package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One of the signed-in provider's quiz attempts (training.yaml MyQuizAttempt), with its result once
 * SUBMITTED: the outcome and the lessons to review, never how many answers were correct nor which
 * (Q9).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyQuizAttemptView(UUID attemptId, UUID moduleId, int version, QuizAttemptStatus status,
		Instant issuedAt, Instant expiresAt, @Nullable Result result) {

	/**
	 * The server's grade as the provider is told it.
	 * @param receivedAt when the server received the answers, by its clock
	 * @param countsTowardCompletion false only for an attempt the market's offline rule does not count (Q4)
	 * @param missedLessonIds the lessons of the questions answered wrongly, each once, in question
	 * order; only questions that name a lesson count (Q9)
	 */
	public record Result(Instant receivedAt, String language, QuizOutcome outcome, int questionCount,
			int passMarkPercent, boolean countsTowardCompletion, List<String> missedLessonIds) {

		public Result {
			missedLessonIds = List.copyOf(missedLessonIds);
		}

	}

}
