package com.homeservice.api.catalogue.forms;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * The logic layer of a valid form definition: its questions in answer order. Built only by
 * {@link #parse}, which also checks the presentation layer but does not keep it: nothing here
 * depends on a label, a help text, a section or a widget. Two definitions that differ only in
 * their presentation are therefore equal, and validate every answer, and give every dimension,
 * identically.
 *
 * @param questions the questions, in answer order
 */
public record FormDefinition(List<Question> questions) {

	/** The most questions a form may have. */
	public static final int MAX_QUESTIONS = 100;

	public FormDefinition {
		questions = List.copyOf(questions);
		Set<String> ids = new LinkedHashSet<>();
		for (Question question : questions) {
			if (!ids.add(question.id())) {
				throw new IllegalArgumentException("Repeated question id " + question.id());
			}
		}
	}

	/**
	 * The definition, if it follows every rule of the format.
	 * @throws InvalidFormDefinitionException with every problem found
	 */
	public static FormDefinition parse(JsonNode definition) {
		FormDefinitionReader reader = new FormDefinitionReader();
		FormDefinition parsed = reader.read(Objects.requireNonNull(definition, "definition"));
		if (!reader.problems().isEmpty() || parsed == null) {
			throw new InvalidFormDefinitionException(reader.problems());
		}
		return parsed;
	}

	/**
	 * Every way the definition breaks the format, each problem starting with the path of the
	 * offending part; empty if it is valid. Used as the {@code catalogue.form} configuration
	 * validator.
	 */
	public static List<String> problems(JsonNode definition) {
		FormDefinitionReader reader = new FormDefinitionReader();
		reader.read(Objects.requireNonNull(definition, "definition"));
		return reader.problems();
	}

	public Optional<Question> question(String id) {
		return questions.stream().filter(question -> question.id().equals(id)).findFirst();
	}

	/** The pricing dimensions this form can set, in question order. */
	public List<DimensionSpec> dimensions() {
		List<DimensionSpec> dimensions = new ArrayList<>();
		for (Question question : questions) {
			String key = question.dimension();
			if (key == null) {
				continue;
			}
			List<String> codes = question.options().stream().map(Option::dimensionValue).distinct().toList();
			dimensions.add(switch (question.type()) {
				case SINGLE_CHOICE -> new DimensionSpec(key, question.id(), DimensionSpec.Kind.CODE, codes, null, null);
				case MULTI_CHOICE -> new DimensionSpec(key, question.id(), DimensionSpec.Kind.CODES, codes, null, null);
				case NUMBER -> new DimensionSpec(key, question.id(), DimensionSpec.Kind.COUNT, List.of(),
						question.minimum(), question.maximum());
				case BOOLEAN -> new DimensionSpec(key, question.id(), DimensionSpec.Kind.FLAG, List.of(), null, null);
				case TEXT, DATE, TIME -> throw new IllegalStateException("A " + question.type().code()
						+ " question cannot set a dimension");
			});
		}
		return dimensions;
	}

}
