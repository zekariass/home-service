package com.homeservice.api.catalogue.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/**
 * Validation results and errors never print the answers, which can be personal data (Design
 * §5.5, §12.2; AGENTS.md section 7), nor unbounded client input such as unknown answer keys.
 */
class FormValidationTests {

	static final String ACCESS_NOTES = "Blue gate, the code is 4711";

	private final FormDefinition form = FormDefinition.parse(FormVectors.form("all-types"));

	@Test
	void aValidResultPrintsItsDimensionKeysButNoAnswer() {
		ObjectNode answers = baseAnswers().put("access_notes", ACCESS_NOTES);

		FormValidation validation = FormValidator.validate(form, answers);

		assertThat(validation.valid()).isTrue();
		assertThat(validation.toString()).doesNotContain(ACCESS_NOTES).doesNotContain("apartment")
			.contains("bedrooms", "visit_days");
		assertThat(validation.orThrow().toString()).doesNotContain(ACCESS_NOTES).doesNotContain("apartment")
			.contains("bedrooms");
	}

	@Test
	void anInvalidResultAndItsExceptionNeverQuoteAnUnknownKey() {
		String clientKey = "x".repeat(10_000);
		ObjectNode answers = baseAnswers().put("bedrooms", 11).put(clientKey, "value");

		FormValidation validation = FormValidator.validate(form, answers);

		assertThat(validation.errors()).containsExactly(new AnswerError("bedrooms", AnswerErrorCode.ABOVE_MAXIMUM),
				new AnswerError(clientKey, AnswerErrorCode.UNKNOWN_QUESTION));
		assertThat(validation.toString()).contains("bedrooms: above_maximum").doesNotContain("xxxxx").hasSizeLessThan(200);
		assertThatThrownBy(validation::orThrow).isInstanceOf(InvalidFormAnswersException.class)
			.message()
			.contains("2 errors", "bedrooms: above_maximum", "(unknown key): unknown_question")
			.doesNotContain("xxxxx");
	}

	@Test
	void anyNumberOfAnswerKeysGivesOneBoundedError() {
		ObjectNode answers = baseAnswers();
		for (int key = 0; key < 200_000; key++) {
			answers.put("k" + key, key);
		}

		FormValidation validation = FormValidator.validate(form, answers);

		assertThat(validation.errors()).containsExactly(new AnswerError(null, AnswerErrorCode.TOO_MANY_ANSWERS));
		assertThatThrownBy(validation::orThrow).message().hasSizeLessThan(200);
	}

	@Test
	void messagesDescribeAtMostTwentyErrors() {
		java.util.List<AnswerError> errors = java.util.stream.IntStream.range(0, 30)
			.mapToObj(index -> new AnswerError("q" + index, AnswerErrorCode.REQUIRED))
			.toList();

		String message = new InvalidFormAnswersException(errors).getMessage();

		assertThat(message).contains("30 errors", "q19: required", ", ...]").doesNotContain("q20");
	}

	private static ObjectNode baseAnswers() {
		ObjectNode answers = FormVectors.MAPPER.createObjectNode();
		answers.put("property_type", "apartment").put("bedrooms", 1).put("has_pets", false);
		answers.putArray("days").add("mon").add("tue");
		return answers;
	}

}
