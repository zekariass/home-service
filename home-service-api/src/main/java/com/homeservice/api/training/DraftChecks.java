package com.homeservice.api.training;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.training.TrainingInvalidInputException.InputError;

/**
 * The checks of a module's draft (training.yaml {@code replaceAdminTrainingModuleDraft} and
 * {@code publishAdminTrainingModule}). Pointers are into the draft, {@code /content/...}.
 * <p>
 * A draft is accepted incomplete, so staff can save as they go: {@link #checkDraft} looks only at
 * what depends on stored data (the market's languages and categories, the module's files) and at
 * IDs that must be unique. {@link #checkPublication} adds completeness. Rules that depend only on
 * the body and that Bean Validation does not express (a duplicate in a list of unique items, an
 * option ID that reveals correctness) are a 400 ({@link InvalidTrainingRequestException}).
 * <p>
 * Translations: every text of a published version has a translation in each of the module's
 * languages (training.yaml "CONTENT, LANGUAGES AND VERSIONS"). Names, lesson titles, question
 * prompts and option texts are required; a summary or a lesson body that is left empty (no
 * entry in any language) is no text at all, so a lesson can be media only, but one that is
 * written must be written in every language.
 */
final class DraftChecks {

	/** Option ID words that would tell the provider app which option is correct (training.yaml TrainingItemId). */
	/** Words of an option ID that would say whether it is correct. */
	private static final Set<String> REVEALING_WORDS = Set.of("correct", "incorrect", "right", "wrong", "true", "false",
			"yes", "no", "ok");

	/** Beginnings of a word that would say so too ({@code correcta}, {@code correctly}). */
	private static final List<String> REVEALING_STEMS = List.of("correct", "incorrect");

	/**
	 * The fewest questions of a published quiz that may name one lesson (Q9 with Q3). The provider
	 * is told the lessons of the questions they missed, so a lesson named by one question alone
	 * would say which question was wrong, and a single-choice quiz could be solved within the
	 * retakes. ILLUSTRATIVE.
	 * <p>
	 * OPEN-QUESTION (Q9; https://github.com/zekariass/home-service/pull/94): the owner may want a
	 * different minimum per lesson.
	 */
	static final int MIN_QUESTIONS_PER_LESSON = 2;

	private DraftChecks() {
	}

	/**
	 * What a saved draft must already satisfy.
	 * @param marketLanguages the market's languages
	 * @param marketCategories the market's active service category codes
	 * @param usableFiles the module's content files that are not REJECTED
	 * @throws InvalidTrainingRequestException for a body-only rule
	 */
	static List<InputError> checkDraft(TrainingModuleContent content, Set<String> marketLanguages,
			Set<String> marketCategories, Set<UUID> usableFiles) {
		List<InputError> errors = new ArrayList<>();
		requireUnique(content.languages(), "content.languages");
		requireUnique(content.categoryCodes(), "content.categoryCodes");
		for (int i = 0; i < content.languages().size(); i++) {
			if (!marketLanguages.contains(content.languages().get(i))) {
				errors.add(new InputError("/content/languages/" + i, "unknown_language"));
			}
		}
		for (int i = 0; i < content.categoryCodes().size(); i++) {
			if (!marketCategories.contains(content.categoryCodes().get(i))) {
				errors.add(new InputError("/content/categoryCodes/" + i, "unknown_category"));
			}
		}
		names(content.names(), "/content/names", marketLanguages, errors);
		if (content.summaries() != null) {
			texts(content.summaries(), "/content/summaries", marketLanguages, errors);
		}
		Set<String> lessonIds = new HashSet<>();
		for (int i = 0; i < content.lessons().size(); i++) {
			TrainingLesson lesson = content.lessons().get(i);
			String pointer = "/content/lessons/" + i;
			if (!lessonIds.add(lesson.id())) {
				errors.add(new InputError(pointer + "/id", "duplicate_id"));
			}
			texts(lesson.titles(), pointer + "/titles", marketLanguages, errors);
			texts(lesson.bodies(), pointer + "/bodies", marketLanguages, errors);
			media(lesson.media(), pointer + "/media", marketLanguages, usableFiles, errors);
		}
		TrainingQuiz quiz = content.quiz();
		if (quiz != null) {
			Set<String> questionIds = new HashSet<>();
			for (int i = 0; i < quiz.questions().size(); i++) {
				QuizQuestion question = quiz.questions().get(i);
				String pointer = "/content/quiz/questions/" + i;
				if (!questionIds.add(question.id())) {
					errors.add(new InputError(pointer + "/id", "duplicate_id"));
				}
				if (question.lessonId() != null && !lessonIds.contains(question.lessonId())) {
					errors.add(new InputError(pointer + "/lessonId", "unknown_lesson"));
				}
				texts(question.prompts(), pointer + "/prompts", marketLanguages, errors);
				if (question.media() != null) {
					media(question.media(), pointer + "/media", marketLanguages, usableFiles, errors);
				}
				Set<String> optionIds = new HashSet<>();
				for (int j = 0; j < question.options().size(); j++) {
					QuizOption option = question.options().get(j);
					String optionPointer = pointer + "/options/" + j;
					requireNeutral(option.id());
					if (!optionIds.add(option.id())) {
						errors.add(new InputError(optionPointer + "/id", "duplicate_id"));
					}
					texts(option.texts(), optionPointer + "/texts", marketLanguages, errors);
					if (option.media() != null) {
						media(option.media(), optionPointer + "/media", marketLanguages, usableFiles, errors);
					}
				}
			}
		}
		return errors;
	}

	/**
	 * What a draft must satisfy to be published, on top of {@link #checkDraft}.
	 * @param availableFiles the module's content files that are AVAILABLE
	 */
	static List<InputError> checkPublication(TrainingModuleContent content, Set<String> marketLanguages,
			Set<String> marketCategories, Set<UUID> usableFiles, Set<UUID> availableFiles) {
		List<InputError> errors = new ArrayList<>(checkDraft(content, marketLanguages, marketCategories, usableFiles));
		List<String> languages = content.languages();
		if (languages.isEmpty()) {
			errors.add(new InputError("/content/languages", "languages_required"));
		}
		translated(content.names(), true, "/content/names", languages, errors);
		if (content.summaries() != null) {
			translated(content.summaries(), false, "/content/summaries", languages, errors);
		}
		if (content.lessons().isEmpty()) {
			errors.add(new InputError("/content/lessons", "lessons_required"));
		}
		for (int i = 0; i < content.lessons().size(); i++) {
			TrainingLesson lesson = content.lessons().get(i);
			String pointer = "/content/lessons/" + i;
			translated(lesson.titles(), true, pointer + "/titles", languages, errors);
			translated(lesson.bodies(), false, pointer + "/bodies", languages, errors);
			available(lesson.media(), pointer + "/media", usableFiles, availableFiles, errors);
		}
		TrainingQuiz quiz = content.quiz();
		if (quiz == null && !content.practicalSignOffRequired()) {
			errors.add(new InputError("/content/quiz", "assessment_required"));
		}
		if (quiz != null) {
			Map<String, Long> questionsPerLesson = quiz.questions()
				.stream()
				.map(QuizQuestion::lessonId)
				.filter(Objects::nonNull)
				.collect(Collectors.groupingBy(lessonId -> lessonId, Collectors.counting()));
			for (int i = 0; i < quiz.questions().size(); i++) {
				QuizQuestion question = quiz.questions().get(i);
				String pointer = "/content/quiz/questions/" + i;
				String lessonId = question.lessonId();
				if (lessonId != null && questionsPerLesson.getOrDefault(lessonId, 0L) < MIN_QUESTIONS_PER_LESSON) {
					errors.add(new InputError(pointer + "/lessonId", "lesson_needs_more_questions"));
				}
				translated(question.prompts(), true, pointer + "/prompts", languages, errors);
				if (question.media() != null) {
					available(question.media(), pointer + "/media", usableFiles, availableFiles, errors);
				}
				long correct = question.options().stream().filter(option -> Boolean.TRUE.equals(option.correct())).count();
				if (correct == 0) {
					errors.add(new InputError(pointer + "/options", "correct_option_required"));
				}
				else if (correct > 1 && question.type() == QuizQuestionType.SINGLE_CHOICE) {
					errors.add(new InputError(pointer + "/options", "too_many_correct_options"));
				}
				for (int j = 0; j < question.options().size(); j++) {
					QuizOption option = question.options().get(j);
					String optionPointer = pointer + "/options/" + j;
					translated(option.texts(), true, optionPointer + "/texts", languages, errors);
					if (option.media() != null) {
						available(option.media(), optionPointer + "/media", usableFiles, availableFiles, errors);
					}
				}
			}
		}
		return errors;
	}

	/** A name (markets' LocalizedName): its language must be the market's; no length limit. */
	private static void names(List<TrainingText> names, String pointer, Set<String> marketLanguages,
			List<InputError> errors) {
		requireUnique(names.stream().map(TrainingText::language).toList(), pointer);
		for (int i = 0; i < names.size(); i++) {
			if (!marketLanguages.contains(names.get(i).language())) {
				errors.add(new InputError(pointer + "/" + i + "/language", "unknown_language"));
			}
		}
	}

	/** A training text: 1 to 4000 characters (400 otherwise), in one of the market's languages. */
	private static void texts(List<TrainingText> texts, String pointer, Set<String> marketLanguages,
			List<InputError> errors) {
		for (TrainingText text : texts) {
			if (text.text().isEmpty() || text.text().length() > TrainingText.MAX_LENGTH) {
				throw new InvalidTrainingRequestException(pointer + " has a text that is empty or longer than "
						+ TrainingText.MAX_LENGTH + " characters");
			}
		}
		requireUnique(texts.stream().map(TrainingText::language).toList(), pointer);
		for (int i = 0; i < texts.size(); i++) {
			if (!marketLanguages.contains(texts.get(i).language())) {
				errors.add(new InputError(pointer + "/" + i + "/language", "unknown_language"));
			}
		}
	}

	private static void media(List<MediaRef> media, String pointer, Set<String> marketLanguages, Set<UUID> usableFiles,
			List<InputError> errors) {
		for (int i = 0; i < media.size(); i++) {
			MediaRef ref = media.get(i);
			if (!marketLanguages.contains(ref.language())) {
				errors.add(new InputError(pointer + "/" + i + "/language", "unknown_language"));
			}
			if (!usableFiles.contains(ref.fileId())) {
				errors.add(new InputError(pointer + "/" + i + "/fileId", "unknown_file"));
			}
		}
	}

	/** A file that exists but has not passed its checks yet (unknown files are {@link #media}'s). */
	private static void available(List<MediaRef> media, String pointer, Set<UUID> usableFiles, Set<UUID> availableFiles,
			List<InputError> errors) {
		for (int i = 0; i < media.size(); i++) {
			UUID fileId = media.get(i).fileId();
			if (usableFiles.contains(fileId) && !availableFiles.contains(fileId)) {
				errors.add(new InputError(pointer + "/" + i + "/fileId", "file_not_available"));
			}
		}
	}

	/**
	 * The texts have an entry in each of the module's languages. An optional text (a summary, a
	 * lesson body) may instead be empty.
	 */
	private static void translated(List<TrainingText> texts, boolean required, String pointer, List<String> languages,
			List<InputError> errors) {
		if (!required && texts.isEmpty()) {
			return;
		}
		Set<String> written = new HashSet<>();
		texts.forEach(text -> written.add(text.language()));
		if (!written.containsAll(languages) || (required && texts.isEmpty())) {
			errors.add(new InputError(pointer, "translation_missing"));
		}
	}

	private static void requireUnique(List<String> values, String what) {
		if (new HashSet<>(values).size() != values.size()) {
			throw new InvalidTrainingRequestException(what + " has duplicate items");
		}
	}

	/** Option IDs reach the provider app, so they must never say which option is correct. */
	private static void requireNeutral(String optionId) {
		for (String word : optionId.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
			if (REVEALING_WORDS.contains(word) || REVEALING_STEMS.stream().anyMatch(word::startsWith)) {
				throw new InvalidTrainingRequestException("an option ID must not reveal whether it is correct");
			}
		}
	}

}
