package com.homeservice.api.catalogue.forms;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.homeservice.api.OpenApiContract;

import tools.jackson.databind.JsonNode;

/**
 * The JSON Schema of the format ({@code contracts/forms/form-definition.schema.json}) and the
 * backend agree, as far as the contract test's schema subset (types, properties, required,
 * patterns, enums, bounds; no {@code allOf}, {@code if} or {@code oneOf}) can tell: the vector
 * forms and the seed form satisfy it, every invalid definition the vectors mark
 * {@code schemaRejects: false} satisfies it too, and its lists of question types, sensitivities
 * and widgets are the backend's. The {@code schemaRejects: true} flags need a full JSON Schema
 * 2020-12 validator; they were checked with ajv when written, and the TypeScript follow-up in
 * {@code packages/forms} checks them in CI.
 */
class FormDefinitionSchemaTests {

	private final OpenApiContract contract = OpenApiContract.load();

	private final OpenApiContract.Node schema = contract.at("../forms/form-definition.schema.json#");

	static Stream<Arguments> forms() {
		return FormVectors.forms();
	}

	@ParameterizedTest
	@MethodSource("forms")
	void everyVectorFormSatisfiesTheSchema(JsonNode form) {
		assertThat(contract.violations(FormVectors.MAPPER.convertValue(form, Object.class), schema)).isEmpty();
	}

	static Stream<Arguments> definitionsTheSchemaAccepts() {
		return FormVectors.named("invalidDefinitions")
			.filter(arguments -> !((JsonNode) arguments.get()[0]).path("schemaRejects").asBoolean());
	}

	@ParameterizedTest
	@MethodSource("definitionsTheSchemaAccepts")
	void definitionsMarkedAsAcceptedByTheSchemaSatisfyIt(JsonNode vector) {
		assertThat(contract.violations(FormVectors.MAPPER.convertValue(vector.get("definition"), Object.class), schema))
			.isEmpty();
	}

	@Test
	void theIllustrativeSeedFormSatisfiesTheSchemaAndTheBackend() throws java.io.IOException {
		JsonNode seed = FormRewordingTests.seedForm();

		assertThat(contract.violations(FormVectors.MAPPER.convertValue(seed, Object.class), schema)).isEmpty();
		assertThat(FormDefinition.problems(seed)).isEmpty();
	}

	@Test
	void theSchemaListsTheBackendsQuestionTypes() {
		assertThat(enumAt("/$defs/Question/properties/type/enum"))
			.containsExactlyElementsOf(Stream.of(QuestionType.values()).map(QuestionType::code).toList());
	}

	@Test
	void theSchemaListsTheBackendsSensitivities() {
		assertThat(enumAt("/$defs/Question/properties/sensitivity/enum"))
			.containsExactlyElementsOf(Stream.of(Sensitivity.values()).map(Sensitivity::code).toList());
	}

	@Test
	void theSchemaListsTheBackendsWidgets() {
		assertThat(enumAt("/$defs/QuestionUi/properties/widget/enum"))
			.containsExactlyElementsOf(Stream.of(Widget.values()).map(Widget::code).toList());
	}

	private List<String> enumAt(String pointer) {
		return FormVectors.load(FormVectors.SCHEMA).at(pointer).valueStream().map(JsonNode::asString).toList();
	}

}
