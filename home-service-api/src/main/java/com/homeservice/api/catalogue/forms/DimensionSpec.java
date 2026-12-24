package com.homeservice.api.catalogue.forms;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * A pricing dimension a form can set, for pricing (P0.23) to check its rules against: which
 * question sets it, of what kind, and its possible values.
 *
 * @param key the dimension, for example {@code bedrooms}
 * @param question the id of the question that sets it
 * @param kind the kind of value
 * @param codes for {@link Kind#CODE} and {@link Kind#CODES}: the possible codes, in option order,
 * without repeats
 * @param minimum for {@link Kind#COUNT}: the smallest value
 * @param maximum for {@link Kind#COUNT}: the largest value
 */
public record DimensionSpec(String key, String question, Kind kind, List<String> codes, @Nullable Long minimum,
		@Nullable Long maximum) {

	public DimensionSpec {
		Objects.requireNonNull(key, "key");
		Objects.requireNonNull(question, "question");
		Objects.requireNonNull(kind, "kind");
		codes = List.copyOf(codes);
	}

	/** The kind of value, matching {@link DimensionValue}'s variants. */
	public enum Kind {

		/** {@link DimensionValue.Count}. */
		COUNT,

		/** {@link DimensionValue.Code}. */
		CODE,

		/** {@link DimensionValue.Flag}. */
		FLAG,

		/** {@link DimensionValue.Codes}. */
		CODES

	}

}
