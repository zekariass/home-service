package com.homeservice.api.catalogue.forms;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.provider.Arguments;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Loads {@code contracts/test-vectors/forms.json}, the form vectors shared with the TypeScript
 * validator in {@code packages/forms}. Maven runs tests from {@code home-service-api}, so the file
 * is one level up. Read with a default mapper, so decimals are doubles, as in JavaScript.
 */
public final class FormVectors {

	static final Path FILE = Path.of("..", "contracts", "test-vectors", "forms.json");

	static final Path SCHEMA = Path.of("..", "contracts", "forms", "form-definition.schema.json");

	static final JsonMapper MAPPER = JsonMapper.builder().build();

	public static final JsonNode ROOT = load(FILE);

	private FormVectors() {
	}

	static JsonNode load(Path file) {
		if (!Files.isRegularFile(file)) {
			throw new IllegalStateException("Shared form file not found at " + file.toAbsolutePath());
		}
		return MAPPER.readTree(file.toFile());
	}

	public static JsonNode form(String name) {
		JsonNode form = ROOT.path("forms").path(name);
		if (form.isMissingNode()) {
			throw new IllegalStateException("No form '" + name + "' in the vectors");
		}
		return form;
	}

	static Stream<Arguments> named(String sectionName) {
		JsonNode section = ROOT.path(sectionName);
		if (!section.isArray() || section.isEmpty()) {
			throw new IllegalStateException("Test-vector section '" + sectionName + "' is missing or empty");
		}
		return section.valueStream().map(vector -> Arguments.argumentSet(vector.path("id").asString(), vector));
	}

	static Stream<Arguments> forms() {
		return ROOT.path("forms").propertyStream()
			.map(entry -> Arguments.argumentSet(entry.getKey(), entry.getValue()));
	}

	/** The errors a vector expects, in order. */
	public static List<AnswerError> errors(JsonNode vector) {
		return vector.path("errors").valueStream()
			.map(error -> new AnswerError(error.path("question").isNull() ? null : error.path("question").asString(),
					AnswerErrorCode.valueOf(error.path("code").asString().toUpperCase(Locale.ROOT))))
			.toList();
	}

	/** A copy of a JSON value in which numbers compare by value (3, 3L and 3.0 are equal). */
	public static JsonNode comparable(@Nullable Object value) {
		JsonNode tree = (value instanceof JsonNode node) ? node : MAPPER.valueToTree(value);
		return byValue(tree);
	}

	private static JsonNode byValue(JsonNode node) {
		JsonNodeFactory nodes = MAPPER.getNodeFactory();
		if (node.isNumber()) {
			return nodes.numberNode(node.decimalValue().stripTrailingZeros());
		}
		if (node.isArray()) {
			ArrayNode array = nodes.arrayNode();
			node.forEach(element -> array.add(byValue(element)));
			return array;
		}
		if (node.isObject()) {
			ObjectNode object = nodes.objectNode();
			node.propertyStream().forEach(entry -> object.set(entry.getKey(), byValue(entry.getValue())));
			return object;
		}
		return node;
	}

}
