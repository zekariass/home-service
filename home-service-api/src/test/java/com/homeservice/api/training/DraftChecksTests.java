package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.content;
import static com.homeservice.api.training.TrainingFixtures.option;
import static com.homeservice.api.training.TrainingFixtures.texts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.homeservice.api.training.TrainingInvalidInputException.InputError;

/** {@link DraftChecks}: what a saved draft and a publication need (training.yaml publishAdminTrainingModule). */
class DraftChecksTests {

	static final Set<String> LANGUAGES = Set.of("am", "en");

	static final Set<String> CATEGORIES = Set.of("cleaning");

	@Test
	void aCompleteDraftCanBePublished() {
		assertThat(publication(content(true, false))).isEmpty();
		assertThat(publication(content(false, true))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "correct", "correct-a", "a-wrong", "right", "incorrect-2", "Wrong", "correcta", "a-true",
			"yes", "ok", "b-false", "no", "Correct2", "a_right" })
	void anOptionIdMustNotRevealWhetherItIsCorrect(String id) {
		TrainingModuleContent revealing = withQuestion(new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE,
				texts("Test question"), null, List.of(option(id, true), option("b", false)), null));

		assertThatThrownBy(() -> draft(revealing)).isInstanceOf(InvalidTrainingRequestException.class);
	}

	@Test
	void neutralOptionIdsAreAccepted() {
		TrainingModuleContent neutral = withQuestion(new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE,
				texts("Test question"), null, List.of(option("a", true), option("bright", false), option("okra", false),
						option("note-2", false)), null));

		assertThat(draft(neutral)).isEmpty();
	}

	@Test
	void languagesAndCategoriesAreTheMarkets() {
		TrainingModuleContent content = new TrainingModuleContent(texts("Test module"), null, List.of("plumbing"),
				List.of("am", "om"), false, null, content(true, false).lessons(), content(true, false).quiz());

		assertThat(draft(content)).contains(new InputError("/content/languages/1", "unknown_language"),
				new InputError("/content/categoryCodes/0", "unknown_category"));
	}

	@Test
	void idsAreUniqueWhereTheyMustBe() {
		TrainingModuleContent base = content(true, false);
		TrainingModuleContent content = new TrainingModuleContent(base.names(), null, base.categoryCodes(),
				base.languages(), false, null, List.of(base.lessons().get(0), base.lessons().get(0)),
				new TrainingQuiz(List.of(new QuizQuestion("q-1", QuizQuestionType.MULTIPLE_CHOICE, texts("Test"), null,
						List.of(option("a", true), option("a", false)), null))));

		assertThat(draft(content)).containsExactly(new InputError("/content/lessons/1/id", "duplicate_id"),
				new InputError("/content/quiz/questions/0/options/1/id", "duplicate_id"));
	}

	/** Q9: a question's lesson, which a provider who misses it is told to review, is one of the draft's. */
	@Test
	void aQuestionsLessonIsOneOfTheDrafts() {
		TrainingModuleContent known = withQuestion(new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE,
				texts("Test question"), null, List.of(option("a", true), option("b", false)), "lesson-1"));
		TrainingModuleContent unknown = withQuestion(new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE,
				texts("Test question"), null, List.of(option("a", true), option("b", false)), "lesson-9"));

		assertThat(draft(known)).isEmpty();
		assertThat(draft(unknown))
			.containsExactly(new InputError("/content/quiz/questions/0/lessonId", "unknown_lesson"));
	}

	/**
	 * Q9: a published lesson is named by at least two questions, so the lessons a provider is told
	 * to review never say which question was wrong. A draft may have fewer.
	 */
	@Test
	void aLessonNamedByOneQuestionOnlyIsNotPublished() {
		TrainingModuleContent one = withQuestion(new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE,
				texts("Test question"), null, List.of(option("a", true), option("b", false)), "lesson-1"));

		assertThat(draft(one)).isEmpty();
		assertThat(publication(one))
			.containsExactly(new InputError("/content/quiz/questions/0/lessonId", "lesson_needs_more_questions"));
		assertThat(publication(content(true, false))).isEmpty();
	}

	@Test
	void everyMediaFileMustBeOneOfTheModules() {
		TrainingModuleContent base = content(true, false);
		TrainingLesson lesson = new TrainingLesson("lesson-1", texts("Test"), List.of(),
				List.of(new MediaRef("en", UUID.randomUUID())));
		TrainingModuleContent content = new TrainingModuleContent(base.names(), null, base.categoryCodes(),
				base.languages(), false, null, List.of(lesson), base.quiz());

		assertThat(draft(content)).containsExactly(new InputError("/content/lessons/0/media/0/fileId", "unknown_file"));
	}

	@Test
	void aTextIsOneTo4000Characters() {
		TrainingModuleContent base = content(true, false);
		TrainingLesson tooLong = new TrainingLesson("lesson-1",
				List.of(new TrainingText("en", "x".repeat(4001)), new TrainingText("am", "x")), List.of(), List.of());

		assertThatThrownBy(() -> draft(new TrainingModuleContent(base.names(), null, base.categoryCodes(),
				base.languages(), false, null, List.of(tooLong), base.quiz())))
			.isInstanceOf(InvalidTrainingRequestException.class);
	}

	@Test
	void anIncompleteDraftSaysWhatIsMissing() {
		TrainingModuleContent empty = TrainingModuleContent.empty(List.of(new TrainingText("en", "Test module")),
				List.of(), false);

		assertThat(publication(empty)).containsExactlyInAnyOrder(
				new InputError("/content/languages", "languages_required"),
				new InputError("/content/lessons", "lessons_required"),
				new InputError("/content/quiz", "assessment_required"));
	}

	@Test
	void everyTextIsTranslatedIntoEachLanguage() {
		TrainingModuleContent base = content(true, false);
		TrainingLesson english = new TrainingLesson("lesson-1", List.of(new TrainingText("en", "Test")),
				List.of(new TrainingText("am", "Test")), List.of());
		TrainingModuleContent content = new TrainingModuleContent(base.names(), null, base.categoryCodes(),
				base.languages(), false, null, List.of(english), base.quiz());

		assertThat(publication(content)).containsExactlyInAnyOrder(
				new InputError("/content/lessons/0/titles", "translation_missing"),
				new InputError("/content/lessons/0/bodies", "translation_missing"));
	}

	@Test
	void eachQuestionHasItsCorrectOptions() {
		TrainingModuleContent none = withQuestion(new QuizQuestion("q-1", QuizQuestionType.MULTIPLE_CHOICE,
				texts("Test"), null, List.of(option("a", false), option("b", false)), null));
		TrainingModuleContent twoForSingle = withQuestion(new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE,
				texts("Test"), null, List.of(option("a", true), option("b", true)), null));
		TrainingModuleContent twoForMultiple = withQuestion(new QuizQuestion("q-1", QuizQuestionType.MULTIPLE_CHOICE,
				texts("Test"), null, List.of(option("a", true), option("b", true)), null));

		assertThat(publication(none))
			.containsExactly(new InputError("/content/quiz/questions/0/options", "correct_option_required"));
		assertThat(publication(twoForSingle))
			.containsExactly(new InputError("/content/quiz/questions/0/options", "too_many_correct_options"));
		assertThat(publication(twoForMultiple)).isEmpty();
	}

	private static TrainingModuleContent withQuestion(QuizQuestion question) {
		TrainingModuleContent base = content(true, false);
		return new TrainingModuleContent(base.names(), base.summaries(), base.categoryCodes(), base.languages(), false,
				null, base.lessons(), new TrainingQuiz(List.of(question)));
	}

	private static List<InputError> draft(TrainingModuleContent content) {
		return DraftChecks.checkDraft(content, LANGUAGES, CATEGORIES, Set.of());
	}

	private static List<InputError> publication(TrainingModuleContent content) {
		return DraftChecks.checkPublication(content, LANGUAGES, CATEGORIES, Set.of(), Set.of());
	}

}
