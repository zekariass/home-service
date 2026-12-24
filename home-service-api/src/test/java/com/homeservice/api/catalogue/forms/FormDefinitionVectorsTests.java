package com.homeservice.api.catalogue.forms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.JsonNode;

/**
 * The backend accepts every form of the shared vectors and rejects every invalid definition, with
 * a problem at the path the vector names.
 */
class FormDefinitionVectorsTests {

	static Stream<Arguments> forms() {
		return FormVectors.forms();
	}

	static Stream<Arguments> invalidDefinitions() {
		return FormVectors.named("invalidDefinitions");
	}

	@ParameterizedTest
	@MethodSource("forms")
	void acceptsEveryVectorForm(JsonNode form) {
		assertThat(FormDefinition.problems(form)).isEmpty();
		assertThat(FormDefinition.parse(form).questions()).isNotEmpty();
	}

	@ParameterizedTest
	@MethodSource("invalidDefinitions")
	void rejectsEveryInvalidDefinitionAtItsPath(JsonNode vector) {
		JsonNode definition = vector.get("definition");
		String at = vector.path("at").asString();

		assertThat(FormDefinition.problems(definition)).isNotEmpty()
			.anySatisfy(problem -> assertThat(problem).startsWith(at.isEmpty() ? "" : at + ": "));
		assertThatThrownBy(() -> FormDefinition.parse(definition)).isInstanceOf(InvalidFormDefinitionException.class);
	}

}
