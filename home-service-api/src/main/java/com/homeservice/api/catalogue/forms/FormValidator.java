package com.homeservice.api.catalogue.forms;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Validates answers against a form's logic layer, with the rules of
 * {@code contracts/test-vectors/forms.json}, whose {@code rules} list is the specification. It
 * passes every vector there, and the TypeScript validator in {@code packages/forms} (a follow-up)
 * will pass the same ones. In short:
 * <ol>
 * <li>Answers that are not a JSON object give only {@link AnswerErrorCode#NOT_AN_OBJECT}, and
 * answers with more keys than the form has questions only
 * {@link AnswerErrorCode#TOO_MANY_ANSWERS}.</li>
 * <li>Questions are checked in definition order, each giving at most one error; then each answer
 * key that is not a question gives {@link AnswerErrorCode#UNKNOWN_QUESTION}, in UTF-16 code unit
 * order.</li>
 * <li>A question is shown when its condition holds on a shown earlier question's answer, as
 * given and of that question's type. A hidden question must not be answered; a shown, required
 * one must be.</li>
 * <li>Numbers are compared as IEEE 754 doubles, as JavaScript does, range before
 * integrality.</li>
 * </ol>
 */
public final class FormValidator {

	private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

	private FormValidator() {
	}

	/** Validates {@code answers}; a Java {@code null} counts as JSON {@code null}. */
	public static FormValidation validate(FormDefinition form, @Nullable JsonNode answers) {
		if (answers == null || !answers.isObject()) {
			return new FormValidation(List.of(new AnswerError(null, AnswerErrorCode.NOT_AN_OBJECT)), null, null);
		}
		if (answers.size() > form.questions().size()) {
			return new FormValidation(List.of(new AnswerError(null, AnswerErrorCode.TOO_MANY_ANSWERS)), null, null);
		}
		List<AnswerError> errors = new ArrayList<>();
		Map<String, Boolean> shown = new HashMap<>();
		ObjectNode normalized = NODES.objectNode();
		Map<String, DimensionValue> dimensions = new LinkedHashMap<>();
		Set<String> questionIds = new HashSet<>();

		for (Question question : form.questions()) {
			questionIds.add(question.id());
			JsonNode answer = answers.get(question.id());
			boolean isShown = isShown(question, answers, shown, form);
			shown.put(question.id(), isShown);
			boolean empty = isEmpty(question, answer);
			if (!isShown) {
				if (!empty) {
					errors.add(new AnswerError(question.id(), AnswerErrorCode.HIDDEN));
				}
				continue;
			}
			if (empty) {
				if (question.required()) {
					errors.add(new AnswerError(question.id(), AnswerErrorCode.REQUIRED));
				}
				continue;
			}
			AnswerErrorCode error = check(question, answer);
			if (error != null) {
				errors.add(new AnswerError(question.id(), error));
				continue;
			}
			normalized.set(question.id(), normalize(question, answer));
			DimensionValue dimension = dimension(question, answer);
			if (dimension != null) {
				dimensions.put(question.dimension(), dimension);
			}
		}

		Set<String> unknown = new TreeSet<>();
		for (String key : answers.propertyNames()) {
			if (!questionIds.contains(key)) {
				unknown.add(key);
			}
		}
		unknown.forEach(key -> errors.add(new AnswerError(key, AnswerErrorCode.UNKNOWN_QUESTION)));

		if (!errors.isEmpty()) {
			return new FormValidation(errors, null, null);
		}
		return new FormValidation(List.of(), normalized, new PricingDimensions(dimensions));
	}

	private static boolean isShown(Question question, JsonNode answers, Map<String, Boolean> shown,
			FormDefinition form) {
		Condition condition = question.showIf();
		if (condition == null) {
			return true;
		}
		if (!Boolean.TRUE.equals(shown.get(condition.question()))) {
			return false;
		}
		Question target = form.question(condition.question()).orElseThrow();
		JsonNode answer = answers.get(target.id());
		if (answer == null) {
			return false;
		}
		return switch (condition.operator()) {
			case EQUALS, IN -> condition.values().stream().anyMatch(value -> matches(target, answer, value));
			case INCLUDES -> answer.isArray() && allStrings(answer)
					&& answer.valueStream().anyMatch(element -> element.stringValue().equals(condition.values().get(0)));
		};
	}

	/** Whether a single answer, as given and of the target's type, equals one condition value. */
	private static boolean matches(Question target, JsonNode answer, Object value) {
		return switch (target.type()) {
			case SINGLE_CHOICE -> answer.isString() && answer.stringValue().equals(value);
			case BOOLEAN -> answer.isBoolean() && value.equals(answer.booleanValue());
			case NUMBER -> answer.isNumber() && answer.doubleValue() == ((Long) value).doubleValue();
			default -> false;
		};
	}

	private static boolean isEmpty(Question question, @Nullable JsonNode answer) {
		if (answer == null || answer.isNull()) {
			return true;
		}
		return switch (question.type()) {
			case MULTI_CHOICE -> answer.isArray() && answer.isEmpty();
			case TEXT -> answer.isString() && FormValues.isBlank(answer.stringValue());
			default -> false;
		};
	}

	/** The one error of a shown, non-empty answer, in the shared check order, or {@code null}. */
	private static @Nullable AnswerErrorCode check(Question question, JsonNode answer) {
		return switch (question.type()) {
			case SINGLE_CHOICE -> {
				if (!answer.isString()) {
					yield AnswerErrorCode.WRONG_TYPE;
				}
				yield question.option(answer.stringValue()).isPresent() ? null : AnswerErrorCode.UNKNOWN_OPTION;
			}
			case MULTI_CHOICE -> checkMultiChoice(question, answer);
			case NUMBER -> {
				if (!answer.isNumber()) {
					yield AnswerErrorCode.WRONG_TYPE;
				}
				double value = answer.doubleValue();
				if (value < question.minimum()) {
					yield AnswerErrorCode.BELOW_MINIMUM;
				}
				if (value > question.maximum()) {
					yield AnswerErrorCode.ABOVE_MAXIMUM;
				}
				yield (value == Math.rint(value)) ? null : AnswerErrorCode.NOT_AN_INTEGER;
			}
			case BOOLEAN -> answer.isBoolean() ? null : AnswerErrorCode.WRONG_TYPE;
			case TEXT -> {
				if (!answer.isString()) {
					yield AnswerErrorCode.WRONG_TYPE;
				}
				if (!FormValues.isStorableText(answer.stringValue())) {
					yield AnswerErrorCode.INVALID_TEXT;
				}
				int length = FormValues.codePoints(answer.stringValue());
				if (question.minLength() != null && length < question.minLength()) {
					yield AnswerErrorCode.TOO_SHORT;
				}
				yield (length > question.maxLength()) ? AnswerErrorCode.TOO_LONG : null;
			}
			case DATE -> checkDateOrTime(question, answer, FormValues.isDate(answer.isString() ? answer.stringValue() : ""),
					AnswerErrorCode.INVALID_DATE);
			case TIME -> checkDateOrTime(question, answer, FormValues.isTime(answer.isString() ? answer.stringValue() : ""),
					AnswerErrorCode.INVALID_TIME);
		};
	}

	private static @Nullable AnswerErrorCode checkMultiChoice(Question question, JsonNode answer) {
		if (!answer.isArray() || !allStrings(answer)) {
			return AnswerErrorCode.WRONG_TYPE;
		}
		Set<String> selected = new HashSet<>();
		boolean duplicate = false;
		for (JsonNode element : answer) {
			if (question.option(element.stringValue()).isEmpty()) {
				return AnswerErrorCode.UNKNOWN_OPTION;
			}
			duplicate |= !selected.add(element.stringValue());
		}
		if (duplicate) {
			return AnswerErrorCode.DUPLICATE_OPTION;
		}
		if (question.minSelected() != null && answer.size() < question.minSelected()) {
			return AnswerErrorCode.TOO_FEW_SELECTED;
		}
		if (question.maxSelected() != null && answer.size() > question.maxSelected()) {
			return AnswerErrorCode.TOO_MANY_SELECTED;
		}
		return null;
	}

	private static @Nullable AnswerErrorCode checkDateOrTime(Question question, JsonNode answer, boolean wellFormed,
			AnswerErrorCode invalid) {
		if (!answer.isString()) {
			return AnswerErrorCode.WRONG_TYPE;
		}
		if (!wellFormed) {
			return invalid;
		}
		// Both formats have fixed widths and ordered fields, so text order is time order.
		String value = answer.stringValue();
		if (question.earliest() != null && value.compareTo(question.earliest()) < 0) {
			return AnswerErrorCode.BELOW_MINIMUM;
		}
		if (question.latest() != null && value.compareTo(question.latest()) > 0) {
			return AnswerErrorCode.ABOVE_MAXIMUM;
		}
		return null;
	}

	private static boolean allStrings(JsonNode array) {
		return array.valueStream().allMatch(JsonNode::isString);
	}

	private static JsonNode normalize(Question question, JsonNode answer) {
		return switch (question.type()) {
			case NUMBER -> NODES.numberNode((long) answer.doubleValue());
			case MULTI_CHOICE -> {
				ArrayNode codes = NODES.arrayNode();
				selectedOptions(question, answer).forEach(option -> codes.add(option.code()));
				yield codes;
			}
			default -> answer.deepCopy();
		};
	}

	private static @Nullable DimensionValue dimension(Question question, JsonNode answer) {
		if (question.dimension() == null) {
			return null;
		}
		return switch (question.type()) {
			case SINGLE_CHOICE -> new DimensionValue.Code(question.option(answer.stringValue()).orElseThrow().dimensionValue());
			case MULTI_CHOICE -> new DimensionValue.Codes(
					selectedOptions(question, answer).stream().map(Option::dimensionValue).distinct().toList());
			case NUMBER -> new DimensionValue.Count((long) answer.doubleValue());
			case BOOLEAN -> new DimensionValue.Flag(answer.booleanValue());
			case TEXT, DATE, TIME -> throw new IllegalStateException("A " + question.type().code()
					+ " question cannot set a dimension");
		};
	}

	/** The options a valid multiple-choice answer selects, in option order. */
	private static List<Option> selectedOptions(Question question, JsonNode answer) {
		Set<String> selected = new HashSet<>();
		answer.forEach(element -> selected.add(element.stringValue()));
		return question.options().stream().filter(option -> selected.contains(option.code())).toList();
	}

}
