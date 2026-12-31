package com.homeservice.api.training;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One version of a module in one language, as the provider app shows it, also offline
 * (training.yaml MyTrainingModuleContent). It has NO ANSWER KEYS: no type here says whether an
 * option is correct, because the server grades (training.yaml "QUIZZES").
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyTrainingModuleContentView(UUID moduleId, String code, int version, String language, String title,
		@Nullable String summary, boolean practicalSignOffRequired, List<Lesson> lessons, @Nullable Quiz quiz) {

	/** A lesson in one language. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Lesson(String id, String title, @Nullable String body, List<TrainingMediaFileView> media) {
	}

	/** The version's quiz, with its pass mark (Q2), so the app can say what is needed. */
	public record Quiz(int questionCount, int passMarkPercent, List<Question> questions) {
	}

	/** A question in one language, without its answer key. */
	public record Question(String id, QuizQuestionType type, String prompt, List<TrainingMediaFileView> media,
			List<Option> options) {
	}

	/** An option in one language. Never says whether it is correct. */
	public record Option(String id, String text, List<TrainingMediaFileView> media) {
	}

}
