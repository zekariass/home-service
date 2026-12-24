package com.homeservice.api.catalogue.forms;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.JsonNode;

/**
 * Runs the shared answer vectors in {@code contracts/test-vectors/forms.json} through the backend
 * validator. The TypeScript validator in {@code packages/forms} (a follow-up) will run the same
 * vectors, so that an answer either rejects, the other rejects with the same errors (Plan P0.21,
 * done-when).
 */
class FormAnswerVectorsTests {

	static Stream<Arguments> answerVectors() {
		return FormVectors.named("answerVectors");
	}

	@ParameterizedTest
	@MethodSource("answerVectors")
	void validatesAsTheVectorSays(JsonNode vector) {
		FormDefinition form = FormDefinition.parse(FormVectors.form(vector.path("form").asString()));

		FormValidation result = FormValidator.validate(form, vector.get("answers"));

		List<AnswerError> expected = FormVectors.errors(vector);
		assertThat(result.errors()).containsExactlyElementsOf(expected);
		if (expected.isEmpty()) {
			assertThat(FormVectors.comparable(result.normalized())).isEqualTo(FormVectors.comparable(vector.get("normalized")));
			assertThat(FormVectors.comparable(result.dimensions().json()))
				.isEqualTo(FormVectors.comparable(vector.get("dimensions")));
		}
		else {
			assertThat(result.normalized()).isNull();
			assertThat(result.dimensions()).isNull();
		}
	}

	@Test
	void everyValidVectorStatesItsNormalizedAnswersAndDimensions() {
		answerVectors().map(arguments -> (JsonNode) arguments.get()[0])
			.filter(vector -> vector.path("errors").isEmpty())
			.forEach(vector -> assertThat(vector.has("normalized") && vector.has("dimensions"))
				.as(vector.path("id").asString())
				.isTrue());
	}

	@Test
	void theVectorsCoverEveryErrorCode() {
		List<String> used = answerVectors().map(arguments -> (JsonNode) arguments.get()[0])
			.flatMap(vector -> vector.path("errors").valueStream())
			.map(error -> error.path("code").asString())
			.distinct()
			.toList();

		assertThat(used).containsExactlyInAnyOrderElementsOf(
				Stream.of(AnswerErrorCode.values()).map(AnswerErrorCode::code).toList());
	}

	@Test
	void theErrorCodesAreTheSharedOnesInTheSharedOrder() {
		assertThat(FormVectors.ROOT.path("errorCodes").valueStream().map(JsonNode::asString))
			.containsExactlyElementsOf(Stream.of(AnswerErrorCode.values()).map(AnswerErrorCode::code).toList());
	}

}
