package com.homeservice.api.training;

import static com.homeservice.api.training.TrainingFixtures.answer;
import static com.homeservice.api.training.TrainingFixtures.option;
import static com.homeservice.api.training.TrainingFixtures.submission;
import static com.homeservice.api.training.TrainingFixtures.texts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.homeservice.api.training.TrainingInvalidInputException.InputError;

/**
 * {@link Grading}: validation that never depends on the answer key, all-or-nothing grading, the
 * integer pass mark, and the submission fingerprint's canonical form (training.yaml "QUIZZES").
 */
class GradingTests {

	static final List<String> LANGUAGES = List.of("am", "en");

	/** Two quizzes with the same questions and options and different answer keys. */
	static final TrainingQuiz KEY_A = quiz(true, false, true, false, true);

	static final TrainingQuiz KEY_B = quiz(false, true, false, true, false);

	@Test
	void whatIsWrongWithASubmissionNeverDependsOnTheAnswerKey() {
		List<QuizSubmission> submissions = new ArrayList<>();
		for (String single : List.of("a", "b", "z")) {
			for (List<String> multiple : List.of(List.of("a"), List.of("b"), List.of("c"), List.of("a", "b"),
					List.of("a", "c"), List.of("b", "c"), List.of("a", "b", "c"), List.of("a", "z"))) {
				submissions.add(submission("en", answer("q-1", single), answer("q-2", multiple.toArray(String[]::new))));
			}
		}
		submissions.add(submission("en", answer("q-1", "a", "b"), answer("q-2", "a")));
		submissions.add(submission("en", answer("q-1", "a")));
		submissions.add(submission("om", answer("q-1", "a"), answer("q-2", "a")));

		for (QuizSubmission submission : submissions) {
			assertThat(Grading.check(KEY_A, LANGUAGES, submission)).as(submission.answers().toString())
				.isEqualTo(Grading.check(KEY_B, LANGUAGES, submission));
		}
	}

	@Test
	void anyNumberOfOptionsOfAMultipleChoiceQuestionIsAccepted() {
		for (List<String> chosen : List.of(List.of("a"), List.of("a", "b"), List.of("a", "b", "c"))) {
			assertThat(Grading.check(KEY_A, LANGUAGES,
					submission("en", answer("q-1", "a"), answer("q-2", chosen.toArray(String[]::new)))))
				.isEmpty();
		}
	}

	@Test
	void moreThanOneOptionOfASingleChoiceQuestionIsTooMany() {
		assertThat(Grading.check(KEY_A, LANGUAGES, submission("en", answer("q-1", "a", "b"), answer("q-2", "a"))))
			.containsExactly(new InputError("/answers/0/optionIds", "too_many_options"));
	}

	@Test
	void everyQuestionIsAnsweredExactlyOnceWithItsOwnOptions() {
		assertThat(Grading.check(KEY_A, LANGUAGES, submission("am", answer("q-2", "a"))))
			.containsExactly(new InputError("/answers", "answer_missing"));
		assertThat(Grading.check(KEY_A, LANGUAGES,
				submission("am", answer("q-1", "a"), answer("q-2", "a"), answer("q-2", "b"))))
			.containsExactly(new InputError("/answers/2/questionId", "duplicate_answer"));
		assertThat(Grading.check(KEY_A, LANGUAGES, submission("am", answer("q-1", "c"), answer("q-2", "a"))))
			.containsExactly(new InputError("/answers/0/optionIds/0", "unknown_option"));
		assertThatThrownBy(() -> Grading.check(KEY_A, LANGUAGES,
				submission("am", answer("q-1", "a"), answer("q-2", "a", "a"))))
			.isInstanceOf(InvalidTrainingRequestException.class);
	}

	@Test
	void aQuestionIsCorrectOnlyWithExactlyItsCorrectOptions() {
		// KEY_A: q-1 a; q-2 a and c.
		assertThat(Grading.grade(KEY_A, submission("en", answer("q-1", "a"), answer("q-2", "c", "a")), 100).outcome())
			.isEqualTo(QuizOutcome.PASSED);
		Grading.Graded partial = Grading.grade(KEY_A, submission("en", answer("q-1", "a"), answer("q-2", "a")), 50);
		assertThat(partial.correctCount()).isEqualTo(1);
		assertThat(partial.answers()).extracting(ContentCodec.StoredAnswer::correct).containsExactly(true, false);
		assertThat(Grading.grade(KEY_A, submission("en", answer("q-1", "a"), answer("q-2", "a", "b", "c")), 50)
			.correctCount()).isEqualTo(1);
	}

	@Test
	void thePassMarkIsComparedInIntegers() {
		TrainingQuiz three = new TrainingQuiz(List.of(single("q-1"), single("q-2"), single("q-3")));
		QuizSubmission twoOfThree = submission("en", answer("q-1", "a"), answer("q-2", "a"), answer("q-3", "b"));

		// 2 of 3 is 66.67%: it passes a mark of 66 and fails one of 67, with no rounding.
		assertThat(Grading.grade(three, twoOfThree, 66).outcome()).isEqualTo(QuizOutcome.PASSED);
		assertThat(Grading.grade(three, twoOfThree, 67).outcome()).isEqualTo(QuizOutcome.FAILED);
		assertThat(Grading.grade(three, submission("en", answer("q-1", "a"), answer("q-2", "a"), answer("q-3", "a")),
				100).outcome()).isEqualTo(QuizOutcome.PASSED);
	}

	@Test
	void theFingerprintCoversTheLanguageAndTheAnswersAsSetsOnly() {
		QuizSubmission first = new QuizSubmission("en", List.of(answer("q-1", "a"), answer("q-2", "a", "c")),
				Instant.parse("2027-01-10T06:00:00Z"), Instant.parse("2027-01-10T06:10:00Z"), true);
		QuizSubmission reordered = new QuizSubmission("en", List.of(answer("q-2", "c", "a"), answer("q-1", "a")), null,
				null, false);

		assertThat(Grading.canonical(reordered)).isEqualTo(Grading.canonical(first));
		assertThat(Grading.canonical(submission("am", answer("q-1", "a"), answer("q-2", "a", "c"))))
			.isNotEqualTo(Grading.canonical(first));
		assertThat(Grading.canonical(submission("en", answer("q-1", "a"), answer("q-2", "a"))))
			.isNotEqualTo(Grading.canonical(first));
		assertThat(Grading.canonical(submission("en", answer("q-1", "a"), answer("q-2", "a", "c", "b"))))
			.isNotEqualTo(Grading.canonical(first));
	}

	private static TrainingQuiz quiz(boolean q1a, boolean q1b, boolean q2a, boolean q2b, boolean q2c) {
		return new TrainingQuiz(List.of(
				new QuizQuestion("q-1", QuizQuestionType.SINGLE_CHOICE, texts("Test question one"), null,
						List.of(option("a", q1a), option("b", q1b)), null),
				new QuizQuestion("q-2", QuizQuestionType.MULTIPLE_CHOICE, texts("Test question two"), null,
						List.of(option("a", q2a), option("b", q2b), option("c", q2c)), null)));
	}

	private static QuizQuestion single(String id) {
		return new QuizQuestion(id, QuizQuestionType.SINGLE_CHOICE, texts("Test question"), null,
				List.of(option("a", true), option("b", false)), null);
	}

}
