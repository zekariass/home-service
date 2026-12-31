package com.homeservice.api.training;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * The answers of a quiz attempt: the chosen option IDs, one answer per question. No score: the
 * server grades. {@code startedAt}, {@code completedAt} and {@code takenOffline} are the device's
 * claims, stored and shown to staff, never used for a rule, and left out of the fingerprint.
 */
public record QuizSubmission(String language, List<Answer> answers, @Nullable Instant startedAt,
		@Nullable Instant completedAt, @Nullable Boolean takenOffline) {

	public QuizSubmission {
		answers = List.copyOf(answers);
	}

	/** The options chosen for one question. */
	public record Answer(String questionId, List<String> optionIds) {

		public Answer {
			optionIds = List.copyOf(optionIds);
		}

	}

	@Override
	public String toString() {
		return "QuizSubmission[answers=" + this.answers.size() + "]";
	}

}
