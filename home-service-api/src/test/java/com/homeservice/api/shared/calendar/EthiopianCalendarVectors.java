package com.homeservice.api.shared.calendar;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.stream.Stream;

import org.junit.jupiter.params.provider.Arguments;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads {@code contracts/test-vectors/ethiopian-calendar.json}, the vectors shared with the
 * TypeScript implementation. Maven runs tests from {@code home-service-api}, so the file is one
 * level up.
 */
final class EthiopianCalendarVectors {

	static final Path FILE = Path.of("..", "contracts", "test-vectors", "ethiopian-calendar.json");

	static final JsonNode ROOT = load();

	private EthiopianCalendarVectors() {
	}

	private static JsonNode load() {
		if (!Files.isRegularFile(FILE)) {
			throw new IllegalStateException("Shared test vectors not found at " + FILE.toAbsolutePath());
		}
		return JsonMapper.builder().build().readTree(FILE.toFile());
	}

	static Stream<JsonNode> section(String name) {
		JsonNode section = ROOT.path(name);
		if (!section.isArray() || section.isEmpty()) {
			throw new IllegalStateException("Test-vector section '" + name + "' is missing or empty");
		}
		return section.values().stream();
	}

	static Stream<Arguments> named(String sectionName) {
		return section(sectionName).map(vector -> Arguments.argumentSet(vector.path("id").asString(), vector));
	}

	static LocalDate gregorian(JsonNode vector) {
		return LocalDate.parse(vector.path("gregorian").asString());
	}

	static EthiopianDate ethiopian(JsonNode fields) {
		return EthiopianDate.of(fields.path("year").asInt(), fields.path("month").asInt(), fields.path("day").asInt());
	}

}
