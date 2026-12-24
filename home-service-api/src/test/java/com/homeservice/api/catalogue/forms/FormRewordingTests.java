package com.homeservice.api.catalogue.forms;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Rewording a form changes no price (Plan P0.21, done-when): pricing reads only dimensions, and a
 * reworded, retranslated and reordered form gives exactly the same dimensions (and stored
 * answers) for every answer, because the logic layer does not hold any text.
 */
class FormRewordingTests {

	@Test
	void aRewordedFormHasTheSameLogicLayer() {
		JsonNode original = FormVectors.form("all-types");
		ObjectNode reworded = FormRewording.reword(original);

		assertThat(reworded).isNotEqualTo(original);
		assertThat(FormDefinition.parse(reworded)).isEqualTo(FormDefinition.parse(original));
		assertThat(FormDefinition.parse(reworded).dimensions()).isEqualTo(FormDefinition.parse(original).dimensions());
	}

	@Test
	void rewordingEveryLabelChangesNoDimensionOfAnyAnswer() {
		FormDefinition original = FormDefinition.parse(FormVectors.form("all-types"));
		FormDefinition reworded = FormDefinition.parse(FormRewording.reword(FormVectors.form("all-types")));

		List<JsonNode> validAnswers = validAnswers();
		assertThat(validAnswers).hasSizeGreaterThan(3);
		for (JsonNode answers : validAnswers) {
			FormValidation before = FormValidator.validate(original, answers);
			FormValidation after = FormValidator.validate(reworded, answers);
			assertThat(after.dimensions()).isEqualTo(before.dimensions()).isNotNull();
			assertThat(after.normalized()).isEqualTo(before.normalized());
		}
	}

	@Test
	void theIllustrativeSeedFormKeepsItsLogicWhenReworded() throws IOException {
		JsonNode seed = seedForm();

		assertThat(FormDefinition.parse(FormRewording.reword(seed))).isEqualTo(FormDefinition.parse(seed));
	}

	/** The control: the comparison above does notice a change of the logic layer. */
	@Test
	void renamingADimensionDoesChangeTheDimensions() {
		JsonNode original = FormVectors.form("all-types");
		ObjectNode renamed = FormRewording.reword(original);
		((ObjectNode) renamed.get("questions").get(4)).put("dimension", "rooms");

		JsonNode answers = validAnswers().get(0);
		assertThat(FormValidator.validate(FormDefinition.parse(renamed), answers).dimensions())
			.isNotEqualTo(FormValidator.validate(FormDefinition.parse(original), answers).dimensions());
	}

	static List<JsonNode> validAnswers() {
		return FormVectors.ROOT.path("answerVectors").valueStream()
			.filter(vector -> vector.path("errors").isEmpty() && "all-types".equals(vector.path("form").asString()))
			.map(vector -> vector.get("answers"))
			.toList();
	}

	static JsonNode seedForm() throws IOException {
		try (InputStream input = FormRewordingTests.class
			.getResourceAsStream("/catalogue/illustrative-forms/ET/house-cleaning.json")) {
			return FormVectors.MAPPER.readTree(input);
		}
	}

}
