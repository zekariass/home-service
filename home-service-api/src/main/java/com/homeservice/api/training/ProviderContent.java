package com.homeservice.api.training;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.training.persistence.TrainingModuleEntity;
import com.homeservice.api.training.persistence.TrainingModuleVersionEntity;

/**
 * A version's content as the provider app sees it, in one language: <b>without the answer key</b>.
 * {@link QuizOption#correct()} is never read here, so no provider view can carry it.
 * <p>
 * Content files arrive with P1.T1c (P0.16's training file purpose): until then no published
 * version can reference a media file (drafts refuse them as {@code unknown_file}), so every
 * media list is empty and every download size is 0.
 */
final class ProviderContent {

	private ProviderContent() {
	}

	/**
	 * The language to show: the one asked for, which the version must offer, or else the first of
	 * the provider's languages that it offers, or else its first.
	 * Q12, decided on 2026-12-31: a module counts for certification only when its version is offered,
	 * and reviewed, in every language of the market ({@link CertificationPaths#counting}); a module
	 * for practice may offer fewer. Shown in any language it offers, the provider's own first.
	 * @throws TrainingInvalidInputException {@code language_not_offered}
	 */
	static String language(TrainingModuleContent content, @Nullable String requested, List<String> providerLanguages) {
		if (requested != null) {
			if (!content.languages().contains(requested)) {
				throw new TrainingInvalidInputException("/language", "language_not_offered");
			}
			return requested;
		}
		return providerLanguages.stream()
			.filter(content.languages()::contains)
			.findFirst()
			.orElse(content.languages().getFirst());
	}

	/** The total size of the version's media files in the language: none until P1.T1c. */
	static long sizeBytes(TrainingModuleContent content, String language) {
		return 0;
	}

	static MyTrainingModuleContentView view(TrainingModuleEntity module, TrainingModuleVersionEntity version,
			TrainingModuleContent content, String language, int passMarkPercent) {
		TrainingQuiz quiz = content.quiz();
		return new MyTrainingModuleContentView(module.id(), module.getCode(), version.getVersionNumber(), language,
				required(content.names(), language), optional(content.summaries(), language),
				content.practicalSignOffRequired(),
				content.lessons()
					.stream()
					.map(lesson -> new MyTrainingModuleContentView.Lesson(lesson.id(), required(lesson.titles(), language),
							optional(lesson.bodies(), language), List.of()))
					.toList(),
				(quiz == null) ? null
						: new MyTrainingModuleContentView.Quiz(quiz.questions().size(), passMarkPercent,
								quiz.questions().stream().map(question -> question(question, language)).toList()));
	}

	private static MyTrainingModuleContentView.Question question(QuizQuestion question, String language) {
		return new MyTrainingModuleContentView.Question(question.id(), question.type(),
				required(question.prompts(), language), List.of(),
				question.options()
					.stream()
					.map(option -> new MyTrainingModuleContentView.Option(option.id(), required(option.texts(), language),
							List.of()))
					.toList());
	}

	private static String required(List<TrainingText> texts, String language) {
		return Objects.requireNonNull(optional(texts, language), "A published version has every translation");
	}

	private static @Nullable String optional(@Nullable List<TrainingText> texts, String language) {
		if (texts == null) {
			return null;
		}
		return texts.stream().filter(text -> text.language().equals(language)).map(TrainingText::text).findFirst()
			.orElse(null);
	}

}
