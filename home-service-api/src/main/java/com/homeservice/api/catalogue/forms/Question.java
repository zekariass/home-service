package com.homeservice.api.catalogue.forms;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

/**
 * One question of a form's logic layer. Which of the type-specific fields are set depends on the
 * {@link #type()}; the others are {@code null} (or empty, for options).
 *
 * @param id the answer's key
 * @param type the question type
 * @param required whether a shown question must be answered
 * @param sensitivity how sensitive the answer is
 * @param showIf the condition for showing the question, or {@code null} if it is always shown
 * @param dimension the pricing dimension the answer sets, or {@code null}
 * @param options the options of a choice question, in display order
 * @param minSelected multi_choice: the fewest options a non-empty answer may select
 * @param maxSelected multi_choice: the most options an answer may select
 * @param minimum number: the smallest allowed integer
 * @param maximum number: the largest allowed integer
 * @param unit number: what is counted
 * @param minLength text: the fewest code points of a non-empty answer
 * @param maxLength text: the most code points of an answer
 * @param earliest date ({@code YYYY-MM-DD}) or time ({@code HH:mm}): the earliest allowed value
 * @param latest date or time: the latest allowed value
 */
public record Question(String id, QuestionType type, boolean required, Sensitivity sensitivity,
		@Nullable Condition showIf, @Nullable String dimension, List<Option> options, @Nullable Integer minSelected,
		@Nullable Integer maxSelected, @Nullable Long minimum, @Nullable Long maximum, @Nullable String unit,
		@Nullable Integer minLength, @Nullable Integer maxLength, @Nullable String earliest, @Nullable String latest) {

	public Question {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(sensitivity, "sensitivity");
		options = List.copyOf(options);
	}

	/** The option with this code, if the question has one. */
	public Optional<Option> option(String code) {
		return options.stream().filter(option -> option.code().equals(code)).findFirst();
	}

}
