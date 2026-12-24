package com.homeservice.api.catalogue.forms;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;

/**
 * Reads and checks a form definition (format of {@code contracts/forms/form-definition.schema.json})
 * and collects every problem, each starting with the path of the offending part: dots between
 * property names and map keys, {@code [n]} for array positions.
 */
final class FormDefinitionReader {

	private static final Set<String> ROOT_PROPERTIES = Set.of("questions", "ui");

	private static final Set<String> COMMON_PROPERTIES = Set.of("id", "type", "required", "sensitivity", "showIf");

	private static final Map<QuestionType, Set<String>> TYPE_PROPERTIES = Map.of(
			QuestionType.SINGLE_CHOICE, Set.of("dimension", "options"),
			QuestionType.MULTI_CHOICE, Set.of("dimension", "options", "minSelected", "maxSelected"),
			QuestionType.NUMBER, Set.of("dimension", "min", "max", "unit"),
			QuestionType.BOOLEAN, Set.of("dimension"),
			QuestionType.TEXT, Set.of("minLength", "maxLength"),
			QuestionType.DATE, Set.of("min", "max"),
			QuestionType.TIME, Set.of("min", "max"));

	private static final Set<String> ALL_QUESTION_PROPERTIES = allQuestionProperties();

	private static final Set<String> OPTION_PROPERTIES = Set.of("code", "dimensionValue");

	private static final Set<String> CONDITION_PROPERTIES = Set.of("question", "equals", "in", "includes");

	private static final Set<String> UI_PROPERTIES = Set.of("sections", "questions");

	private static final Set<String> SECTION_PROPERTIES = Set.of("id", "title", "questions");

	private static final Set<String> QUESTION_UI_PROPERTIES = Set.of("label", "help", "unitLabel", "widget", "options");

	private static final Set<String> OPTION_UI_PROPERTIES = Set.of("label", "help");

	private static final Set<String> TRANSLATED_TEXT_PROPERTIES = Set.of("text", "needsReview");

	private static final long NUMBER_BOUND = 1_000_000_000L;

	private static final int MAX_OPTIONS = 50;

	private static final int MAX_SECTIONS = 50;

	private static final int MAX_CONDITION_VALUES = 50;

	private static final int MAX_TEXT_LENGTH = 2000;

	private static final int MAX_LABEL_LENGTH = 500;

	private final List<String> problems = new ArrayList<>();

	List<String> problems() {
		return List.copyOf(problems);
	}

	/** The definition's logic layer, or {@code null} if it is too broken to read. */
	@Nullable FormDefinition read(JsonNode root) {
		if (!root.isObject()) {
			problems.add("the form definition must be a JSON object");
			return null;
		}
		unknownProperties(root, ROOT_PROPERTIES, "", "a form definition");
		List<Question> questions = readQuestions(root.get("questions"));
		readUi(root.get("ui"), questions);
		return problems.isEmpty() ? new FormDefinition(questions) : null;
	}

	private List<Question> readQuestions(@Nullable JsonNode node) {
		if (node == null) {
			problems.add("questions: is required");
			return List.of();
		}
		if (!node.isArray()) {
			problems.add("questions: must be an array");
			return List.of();
		}
		if (node.isEmpty() || node.size() > FormDefinition.MAX_QUESTIONS) {
			problems.add("questions: must hold 1 to " + FormDefinition.MAX_QUESTIONS + " questions");
		}
		Map<String, Question> earlier = new LinkedHashMap<>();
		Set<String> ids = new HashSet<>();
		Set<String> dimensions = new HashSet<>();
		for (int i = 0; i < node.size(); i++) {
			String at = "questions[" + i + "]";
			Question question = readQuestion(node.get(i), at, ids, dimensions, earlier);
			if (question != null && !earlier.containsKey(question.id())) {
				earlier.put(question.id(), question);
			}
		}
		return List.copyOf(earlier.values());
	}

	private @Nullable Question readQuestion(JsonNode node, String at, Set<String> ids, Set<String> dimensions,
			Map<String, Question> earlier) {
		if (!node.isObject()) {
			problems.add(at + ": must be an object");
			return null;
		}
		unknownProperties(node, ALL_QUESTION_PROPERTIES, at, "a question");
		int before = problems.size();

		String id = null;
		JsonNode idNode = node.get("id");
		if (idNode == null || !FormValues.isId(idNode)) {
			problems.add(at + ".id: is required and must be lower case letters, digits and underscores, "
					+ "starting with a letter, at most 40 characters, not constructor");
		}
		else if (!ids.add(idNode.stringValue())) {
			problems.add(at + ".id: repeats question id '" + idNode.stringValue() + "'");
		}
		else {
			id = idNode.stringValue();
		}

		QuestionType type = null;
		JsonNode typeNode = node.get("type");
		if (typeNode == null || !typeNode.isString() || QuestionType.fromCode(typeNode.stringValue()).isEmpty()) {
			problems.add(at + ".type: is required and must be one of " + codes(QuestionType.values()));
		}
		else {
			type = QuestionType.fromCode(typeNode.stringValue()).orElseThrow();
		}

		JsonNode requiredNode = node.get("required");
		if (requiredNode == null || !requiredNode.isBoolean()) {
			problems.add(at + ".required: is required and must be true or false");
		}

		Sensitivity sensitivity = Sensitivity.NORMAL;
		JsonNode sensitivityNode = node.get("sensitivity");
		if (sensitivityNode != null) {
			if (!sensitivityNode.isString() || Sensitivity.fromCode(sensitivityNode.stringValue()).isEmpty()) {
				problems.add(at + ".sensitivity: must be one of " + codes(Sensitivity.values()));
			}
			else {
				sensitivity = Sensitivity.fromCode(sensitivityNode.stringValue()).orElseThrow();
			}
		}

		if (type == null) {
			return null;
		}
		for (String property : node.propertyNames()) {
			if (ALL_QUESTION_PROPERTIES.contains(property) && !COMMON_PROPERTIES.contains(property)
					&& !TYPE_PROPERTIES.get(type).contains(property)) {
				problems.add(at + "." + property + ": is not allowed for a " + type.code() + " question");
			}
		}

		String dimension = null;
		JsonNode dimensionNode = node.get("dimension");
		if (dimensionNode != null && type.canSetDimension()) {
			if (!FormValues.isId(dimensionNode)) {
				problems.add(at + ".dimension: must be lower case letters, digits and underscores, starting with a "
						+ "letter, at most 40 characters, not constructor");
			}
			else if (!dimensions.add(dimensionNode.stringValue())) {
				problems.add(at + ".dimension: repeats dimension '" + dimensionNode.stringValue() + "'");
			}
			else {
				dimension = dimensionNode.stringValue();
			}
		}

		List<Option> options = type.isChoice() ? readOptions(node.get("options"), at, type) : List.of();
		Integer minSelected = null;
		Integer maxSelected = null;
		if (type == QuestionType.MULTI_CHOICE) {
			minSelected = boundedInteger(node.get("minSelected"), at + ".minSelected", 1, MAX_OPTIONS, false);
			maxSelected = boundedInteger(node.get("maxSelected"), at + ".maxSelected", 1, MAX_OPTIONS, false);
			if (minSelected != null && maxSelected != null && minSelected > maxSelected) {
				problems.add(at + ".minSelected: must not be more than maxSelected");
			}
			if (!options.isEmpty() && minSelected != null && minSelected > options.size()) {
				problems.add(at + ".minSelected: must not be more than the number of options");
			}
			if (!options.isEmpty() && maxSelected != null && maxSelected > options.size()) {
				problems.add(at + ".maxSelected: must not be more than the number of options");
			}
		}

		Long minimum = null;
		Long maximum = null;
		String unit = null;
		if (type == QuestionType.NUMBER) {
			minimum = numberBound(node.get("min"), at + ".min");
			maximum = numberBound(node.get("max"), at + ".max");
			if (minimum != null && maximum != null && minimum > maximum) {
				problems.add(at + ".min: must not be more than max");
			}
			JsonNode unitNode = node.get("unit");
			if (unitNode == null || !FormValues.isId(unitNode)) {
				problems.add(at + ".unit: is required for a number question and must be lower case letters, digits "
						+ "and underscores, starting with a letter, at most 40 characters, not constructor");
			}
			else {
				unit = unitNode.stringValue();
			}
		}

		Integer minLength = null;
		Integer maxLength = null;
		if (type == QuestionType.TEXT) {
			minLength = boundedInteger(node.get("minLength"), at + ".minLength", 1, MAX_TEXT_LENGTH, false);
			maxLength = boundedInteger(node.get("maxLength"), at + ".maxLength", 1, MAX_TEXT_LENGTH, true);
			if (minLength != null && maxLength != null && minLength > maxLength) {
				problems.add(at + ".minLength: must not be more than maxLength");
			}
		}

		String earliest = null;
		String latest = null;
		if (type == QuestionType.DATE || type == QuestionType.TIME) {
			earliest = dateOrTime(node.get("min"), at + ".min", type);
			latest = dateOrTime(node.get("max"), at + ".max", type);
			if (earliest != null && latest != null && earliest.compareTo(latest) > 0) {
				problems.add(at + ".min: must not be after max");
			}
		}

		Condition showIf = null;
		JsonNode showIfNode = node.get("showIf");
		if (showIfNode != null) {
			showIf = readCondition(showIfNode, at + ".showIf", earlier);
		}

		if (problems.size() > before || id == null) {
			return null;
		}
		return new Question(id, type, requiredNode.booleanValue(), sensitivity, showIf, dimension, options,
				minSelected, maxSelected, minimum, maximum, unit, minLength, maxLength, earliest, latest);
	}

	private List<Option> readOptions(@Nullable JsonNode node, String at, QuestionType type) {
		if (node == null) {
			problems.add(at + ".options: is required for a " + type.code() + " question");
			return List.of();
		}
		if (!node.isArray() || node.isEmpty() || node.size() > MAX_OPTIONS) {
			problems.add(at + ".options: must be an array of 1 to " + MAX_OPTIONS + " options");
			return List.of();
		}
		List<Option> options = new ArrayList<>();
		Set<String> codes = new HashSet<>();
		for (int j = 0; j < node.size(); j++) {
			String optionAt = at + ".options[" + j + "]";
			JsonNode option = node.get(j);
			if (!option.isObject()) {
				problems.add(optionAt + ": must be an object");
				continue;
			}
			unknownProperties(option, OPTION_PROPERTIES, optionAt, "an option");
			JsonNode code = option.get("code");
			if (code == null || !FormValues.isId(code)) {
				problems.add(optionAt + ".code: is required and must be lower case letters, digits and underscores, "
						+ "starting with a letter, at most 40 characters, not constructor");
				continue;
			}
			if (!codes.add(code.stringValue())) {
				problems.add(optionAt + ".code: repeats option code '" + code.stringValue() + "'");
				continue;
			}
			JsonNode dimensionValue = option.get("dimensionValue");
			if (dimensionValue != null && !FormValues.isId(dimensionValue)) {
				problems.add(optionAt + ".dimensionValue: must be lower case letters, digits and underscores, "
						+ "starting with a letter, at most 40 characters, not constructor");
				continue;
			}
			options.add(new Option(code.stringValue(),
					(dimensionValue != null) ? dimensionValue.stringValue() : code.stringValue()));
		}
		return options;
	}

	private @Nullable Condition readCondition(JsonNode node, String at, Map<String, Question> earlier) {
		if (!node.isObject()) {
			problems.add(at + ": must be an object");
			return null;
		}
		unknownProperties(node, CONDITION_PROPERTIES, at, "a condition");
		JsonNode questionNode = node.get("question");
		Question target = null;
		if (questionNode == null || !questionNode.isString()) {
			problems.add(at + ".question: is required");
		}
		else if (!earlier.containsKey(questionNode.stringValue())) {
			problems.add(at + ".question: must refer to an earlier question");
		}
		else {
			target = earlier.get(questionNode.stringValue());
			if (!target.type().canBeConditionedOn()) {
				problems.add(at + ".question: cannot refer to a " + target.type().code() + " question");
				target = null;
			}
		}
		List<String> operators = new ArrayList<>();
		for (Condition.Operator operator : Condition.Operator.values()) {
			if (node.has(operator.code())) {
				operators.add(operator.code());
			}
		}
		if (operators.size() != 1) {
			problems.add(at + ": must have exactly one of equals, in and includes");
			return null;
		}
		if (target == null) {
			return null;
		}
		Condition.Operator operator = Condition.Operator.valueOf(operators.get(0).toUpperCase(java.util.Locale.ROOT));
		String valueAt = at + "." + operator.code();
		JsonNode valueNode = node.get(operator.code());
		List<Object> values = switch (operator) {
			case EQUALS -> {
				Object value = conditionValue(valueNode, valueAt, target, false);
				yield (value != null) ? List.of(value) : null;
			}
			case IN -> conditionValues(valueNode, valueAt, target);
			case INCLUDES -> {
				if (target.type() != QuestionType.MULTI_CHOICE) {
					problems.add(valueAt + ": can only be used with a multi_choice question");
					yield null;
				}
				Object value = conditionValue(valueNode, valueAt, target, true);
				yield (value != null) ? List.of(value) : null;
			}
		};
		return (values != null) ? new Condition(target.id(), operator, values) : null;
	}

	/** One value compared with the target's answer, or {@code null} after reporting a problem. */
	private @Nullable Object conditionValue(JsonNode value, String at, Question target, boolean includes) {
		switch (target.type()) {
			case SINGLE_CHOICE, MULTI_CHOICE -> {
				if (target.type() == QuestionType.MULTI_CHOICE && !includes) {
					problems.add(at + ": cannot be used with a multi_choice question, use includes");
					return null;
				}
				if (!value.isString() || target.option(value.stringValue()).isEmpty()) {
					problems.add(at + ": must be an option code of '" + target.id() + "'");
					return null;
				}
				return value.stringValue();
			}
			case BOOLEAN -> {
				if (!value.isBoolean()) {
					problems.add(at + ": must be true or false");
					return null;
				}
				return value.booleanValue();
			}
			case NUMBER -> {
				Long number = FormValues.integer(value);
				if (number == null) {
					problems.add(at + ": must be an integer");
					return null;
				}
				return number;
			}
			default -> throw new IllegalStateException("Not a condition target: " + target.type());
		}
	}

	private @Nullable List<Object> conditionValues(JsonNode node, String at, Question target) {
		if (target.type() != QuestionType.SINGLE_CHOICE && target.type() != QuestionType.NUMBER) {
			problems.add(at + ": cannot be used with a " + target.type().code() + " question");
			return null;
		}
		if (!node.isArray() || node.isEmpty() || node.size() > MAX_CONDITION_VALUES) {
			problems.add(at + ": must be an array of 1 to " + MAX_CONDITION_VALUES + " values");
			return null;
		}
		List<Object> values = new ArrayList<>();
		for (JsonNode element : node) {
			Object value = conditionValue(element, at, target, false);
			if (value == null) {
				return null;
			}
			if (values.contains(value)) {
				problems.add(at + ": must not repeat a value");
				return null;
			}
			values.add(value);
		}
		return values;
	}

	private @Nullable Integer boundedInteger(@Nullable JsonNode node, String at, int min, int max, boolean required) {
		if (node == null) {
			if (required) {
				problems.add(at + ": is required and must be an integer from " + min + " to " + max);
			}
			return null;
		}
		Long value = FormValues.integer(node);
		if (value == null || value < min || value > max) {
			problems.add(at + ": must be an integer from " + min + " to " + max);
			return null;
		}
		return value.intValue();
	}

	private @Nullable Long numberBound(@Nullable JsonNode node, String at) {
		Long value = (node != null) ? FormValues.integer(node) : null;
		if (value == null || value < -NUMBER_BOUND || value > NUMBER_BOUND) {
			problems.add(at + ": is required for a number question and must be an integer from -" + NUMBER_BOUND
					+ " to " + NUMBER_BOUND);
			return null;
		}
		return value;
	}

	private @Nullable String dateOrTime(@Nullable JsonNode node, String at, QuestionType type) {
		if (node == null) {
			return null;
		}
		boolean valid = node.isString()
				&& (type == QuestionType.DATE ? FormValues.isDate(node.stringValue())
						: FormValues.isTime(node.stringValue()));
		if (!valid) {
			problems.add(at + (type == QuestionType.DATE ? ": must be a real date, YYYY-MM-DD"
					: ": must be a time from 00:00 to 23:59, HH:mm"));
			return null;
		}
		return node.stringValue();
	}

	private void readUi(@Nullable JsonNode ui, List<Question> questions) {
		if (ui == null) {
			problems.add("ui: is required");
			return;
		}
		if (!ui.isObject()) {
			problems.add("ui: must be an object");
			return;
		}
		unknownProperties(ui, UI_PROPERTIES, "ui", "the ui layer");
		Map<String, Question> byId = questions.stream()
			.collect(Collectors.toMap(Question::id, question -> question, (a, b) -> a, LinkedHashMap::new));
		readSections(ui.get("sections"), byId);
		readQuestionUis(ui.get("questions"), byId);
	}

	private void readSections(@Nullable JsonNode sections, Map<String, Question> questions) {
		if (sections == null) {
			problems.add("ui.sections: is required");
			return;
		}
		if (!sections.isArray() || sections.isEmpty() || sections.size() > MAX_SECTIONS) {
			problems.add("ui.sections: must be an array of 1 to " + MAX_SECTIONS + " sections");
			if (!sections.isArray()) {
				return;
			}
		}
		Set<String> sectionIds = new HashSet<>();
		Set<String> placed = new HashSet<>();
		for (int k = 0; k < sections.size(); k++) {
			String at = "ui.sections[" + k + "]";
			JsonNode section = sections.get(k);
			if (!section.isObject()) {
				problems.add(at + ": must be an object");
				continue;
			}
			unknownProperties(section, SECTION_PROPERTIES, at, "a section");
			JsonNode id = section.get("id");
			if (id == null || !FormValues.isId(id)) {
				problems.add(at + ".id: is required and must be lower case letters, digits and underscores, starting "
						+ "with a letter, at most 40 characters, not constructor");
			}
			else if (!sectionIds.add(id.stringValue())) {
				problems.add(at + ".id: repeats section id '" + id.stringValue() + "'");
			}
			text(section.get("title"), at + ".title", true);
			JsonNode listed = section.get("questions");
			if (listed == null || !listed.isArray() || listed.isEmpty()
					|| listed.size() > FormDefinition.MAX_QUESTIONS) {
				problems.add(at + ".questions: must be an array of 1 to " + FormDefinition.MAX_QUESTIONS
						+ " question ids");
				continue;
			}
			for (int m = 0; m < listed.size(); m++) {
				JsonNode questionId = listed.get(m);
				String questionAt = at + ".questions[" + m + "]";
				if (!questionId.isString() || !questions.containsKey(questionId.stringValue())) {
					problems.add(questionAt + ": is not a question of the form");
				}
				else if (!placed.add(questionId.stringValue())) {
					problems.add(questionAt + ": is already in a section");
				}
			}
		}
		for (String id : questions.keySet()) {
			if (!placed.contains(id)) {
				problems.add("ui.sections: question '" + id + "' is in no section");
			}
		}
	}

	private void readQuestionUis(@Nullable JsonNode node, Map<String, Question> questions) {
		if (node == null || !node.isObject()) {
			problems.add("ui.questions: is required and must be an object");
			return;
		}
		for (String id : node.propertyNames()) {
			if (!questions.containsKey(id)) {
				problems.add("ui.questions." + id + ": is not a question of the form");
			}
		}
		for (Question question : questions.values()) {
			String at = "ui.questions." + question.id();
			JsonNode entry = node.get(question.id());
			if (entry == null) {
				problems.add(at + ": is required");
				continue;
			}
			if (!entry.isObject()) {
				problems.add(at + ": must be an object");
				continue;
			}
			unknownProperties(entry, QUESTION_UI_PROPERTIES, at, "a question's presentation");
			text(entry.get("label"), at + ".label", true);
			text(entry.get("help"), at + ".help", false);
			if (entry.has("unitLabel")) {
				if (question.type() != QuestionType.NUMBER) {
					problems.add(at + ".unitLabel: is only for number questions");
				}
				else {
					text(entry.get("unitLabel"), at + ".unitLabel", true);
				}
			}
			JsonNode widget = entry.get("widget");
			if (widget != null && (!widget.isString() || Widget.fromCode(widget.stringValue())
				.filter(question.type().widgets()::contains)
				.isEmpty())) {
				problems.add(at + ".widget: must be one of " + question.type()
					.widgets()
					.stream()
					.map(Widget::code)
					.sorted()
					.toList() + " for a " + question.type().code() + " question");
			}
			readOptionUis(entry.get("options"), at + ".options", question);
		}
	}

	private void readOptionUis(@Nullable JsonNode node, String at, Question question) {
		if (!question.type().isChoice()) {
			if (node != null) {
				problems.add(at + ": is only for choice questions");
			}
			return;
		}
		if (node != null && !node.isObject()) {
			problems.add(at + ": must be an object");
			return;
		}
		if (node != null) {
			for (String code : node.propertyNames()) {
				if (question.option(code).isEmpty()) {
					problems.add(at + "." + code + ": is not an option of the question");
				}
			}
		}
		for (Option option : question.options()) {
			String optionAt = at + "." + option.code();
			JsonNode entry = (node != null) ? node.get(option.code()) : null;
			if (entry == null) {
				problems.add(optionAt + ": is required");
				continue;
			}
			if (!entry.isObject()) {
				problems.add(optionAt + ": must be an object");
				continue;
			}
			unknownProperties(entry, OPTION_UI_PROPERTIES, optionAt, "an option's presentation");
			text(entry.get("label"), optionAt + ".label", true);
			text(entry.get("help"), optionAt + ".help", false);
		}
	}

	/** A text in several languages: English required, each text 1 to 500 code points, not blank. */
	private void text(@Nullable JsonNode node, String at, boolean required) {
		if (node == null) {
			if (required) {
				problems.add(at + ": is required");
			}
			return;
		}
		if (!node.isObject()) {
			problems.add(at + ": must be an object of texts by language");
			return;
		}
		if (!node.has("en")) {
			problems.add(at + ".en: is required");
		}
		for (String language : node.propertyNames()) {
			String languageAt = at + "." + language;
			if (!FormValues.LANGUAGE_TAG.matcher(language).matches()) {
				problems.add(languageAt + ": is not a language tag");
				continue;
			}
			JsonNode translated = node.get(language);
			if (!translated.isObject()) {
				problems.add(languageAt + ": must be an object with a text");
				continue;
			}
			unknownProperties(translated, TRANSLATED_TEXT_PROPERTIES, languageAt, "a translated text");
			JsonNode text = translated.get("text");
			if (text == null || !text.isString()) {
				problems.add(languageAt + ".text: is required");
			}
			else if (FormValues.isBlank(text.stringValue())) {
				problems.add(languageAt + ".text: must not be blank");
			}
			else if (!FormValues.isStorableText(text.stringValue())) {
				problems.add(languageAt + ".text: must not contain control characters or unpaired surrogates");
			}
			else if (FormValues.codePoints(text.stringValue()) > MAX_LABEL_LENGTH) {
				problems.add(languageAt + ".text: must be at most " + MAX_LABEL_LENGTH + " characters");
			}
			JsonNode needsReview = translated.get("needsReview");
			if (needsReview != null && !needsReview.isBoolean()) {
				problems.add(languageAt + ".needsReview: must be true or false");
			}
		}
	}

	private void unknownProperties(JsonNode node, Set<String> allowed, String at, String what) {
		for (String property : node.propertyNames()) {
			if (!allowed.contains(property)) {
				problems.add((at.isEmpty() ? "" : at + ".") + property + ": is not a property of " + what);
			}
		}
	}

	private static String codes(QuestionType[] types) {
		List<String> codes = new ArrayList<>();
		for (QuestionType type : types) {
			codes.add(type.code());
		}
		return codes.toString();
	}

	private static String codes(Sensitivity[] sensitivities) {
		List<String> codes = new ArrayList<>();
		for (Sensitivity sensitivity : sensitivities) {
			codes.add(sensitivity.code());
		}
		return codes.toString();
	}

	private static Set<String> allQuestionProperties() {
		Set<String> all = new HashSet<>(COMMON_PROPERTIES);
		TYPE_PROPERTIES.values().forEach(all::addAll);
		return Set.copyOf(all);
	}

}
