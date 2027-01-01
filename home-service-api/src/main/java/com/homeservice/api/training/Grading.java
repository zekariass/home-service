package com.homeservice.api.training;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.homeservice.api.training.ContentCodec.StoredAnswer;
import com.homeservice.api.training.TrainingInvalidInputException.InputError;

/**
 * The server's grading of a quiz submission (training.yaml "QUIZZES", "Grading").
 * <p>
 * <b>No 400 or 422 depends on the answer key.</b> {@link #check} looks only at the question type
 * and at the question and option IDs of the attempt's version: every question answered exactly
 * once, IDs the version has, and at most one option for a SINGLE_CHOICE question. Any number of
 * options of a MULTIPLE_CHOICE question is accepted and graded. So a refused submission, which does
 * not use up the attempt, never tells how many options are correct or which. Only {@link #grade}
 * reads the key.
 * <p>
 * A question is answered correctly when the set of options chosen equals the set of its correct
 * options (all or nothing, Q2). The attempt PASSES when
 * {@code correctCount * 100 >= passMarkPercent * questionCount}, in integers, so no rounding is
 * involved.
 */
final class Grading {

	private Grading() {
	}

	/**
	 * What is wrong with a submission, judged without the answer key.
	 * @param languages the languages the attempt's version is offered in
	 * @throws InvalidTrainingRequestException for options repeated within an answer (the
	 * schema's {@code uniqueItems})
	 */
	static List<InputError> check(TrainingQuiz quiz, List<String> languages, QuizSubmission submission) {
		List<InputError> errors = new ArrayList<>();
		if (!languages.contains(submission.language())) {
			errors.add(new InputError("/language", "language_not_offered"));
		}
		Map<String, QuizQuestion> questions = new HashMap<>();
		quiz.questions().forEach(question -> questions.put(question.id(), question));
		Set<String> answered = new HashSet<>();
		for (int i = 0; i < submission.answers().size(); i++) {
			QuizSubmission.Answer answer = submission.answers().get(i);
			String pointer = "/answers/" + i;
			if (new HashSet<>(answer.optionIds()).size() != answer.optionIds().size()) {
				throw new InvalidTrainingRequestException("answers[].optionIds has duplicate items");
			}
			QuizQuestion question = questions.get(answer.questionId());
			if (question == null) {
				errors.add(new InputError(pointer + "/questionId", "unknown_question"));
				continue;
			}
			if (!answered.add(answer.questionId())) {
				errors.add(new InputError(pointer + "/questionId", "duplicate_answer"));
			}
			Set<String> optionIds = question.options().stream().map(QuizOption::id).collect(Collectors.toSet());
			for (int j = 0; j < answer.optionIds().size(); j++) {
				if (!optionIds.contains(answer.optionIds().get(j))) {
					errors.add(new InputError(pointer + "/optionIds/" + j, "unknown_option"));
				}
			}
			if (question.type() == QuizQuestionType.SINGLE_CHOICE && answer.optionIds().size() > 1) {
				errors.add(new InputError(pointer + "/optionIds", "too_many_options"));
			}
		}
		if (!answered.containsAll(questions.keySet())) {
			errors.add(new InputError("/answers", "answer_missing"));
		}
		return errors;
	}

	/** Grades a submission that passed {@link #check}, in the order of the version's questions. */
	static Graded grade(TrainingQuiz quiz, QuizSubmission submission, int passMarkPercent) {
		Map<String, Set<String>> chosen = new HashMap<>();
		submission.answers().forEach(answer -> chosen.put(answer.questionId(), new TreeSet<>(answer.optionIds())));
		List<StoredAnswer> answers = new ArrayList<>();
		int correctCount = 0;
		for (QuizQuestion question : quiz.questions()) {
			Set<String> key = question.options()
				.stream()
				.filter(option -> Boolean.TRUE.equals(option.correct()))
				.map(QuizOption::id)
				.collect(Collectors.toSet());
			Set<String> options = chosen.getOrDefault(question.id(), Set.of());
			boolean correct = options.equals(key);
			if (correct) {
				correctCount++;
			}
			answers.add(new StoredAnswer(question.id(), List.copyOf(options), correct, question.lessonId()));
		}
		int questionCount = quiz.questions().size();
		QuizOutcome outcome = ((long) correctCount * 100 >= (long) passMarkPercent * questionCount) ? QuizOutcome.PASSED
				: QuizOutcome.FAILED;
		return new Graded(outcome, correctCount, answers);
	}

	/**
	 * What a submission's fingerprint covers (training.yaml "QUIZZES"): exactly the language and
	 * the answers as a set keyed by question ID, each with its option IDs as a set. The order of
	 * answers and of option IDs does not matter, and the device's claims are left out. IDs are
	 * lower-case letters, digits and hyphens, so the separators cannot occur in them.
	 */
	static String canonical(QuizSubmission submission) {
		return "language=" + submission.language() + ";answers="
				+ submission.answers()
					.stream()
					.sorted(Comparator.comparing(QuizSubmission.Answer::questionId)
						.thenComparing(answer -> String.join(",", new TreeSet<>(answer.optionIds()))))
					.map(answer -> answer.questionId() + "=" + String.join(",", new TreeSet<>(answer.optionIds())))
					.collect(Collectors.joining(";"));
	}

	/** The server's grade: the outcome, the number of correct answers (staff only) and each answer. */
	record Graded(QuizOutcome outcome, int correctCount, List<StoredAnswer> answers) {

		@Override
		public String toString() {
			return "Graded[outcome=" + this.outcome + "]";
		}

	}

}
