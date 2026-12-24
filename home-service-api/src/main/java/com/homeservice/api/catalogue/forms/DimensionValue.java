package com.homeservice.api.catalogue.forms;

import java.util.List;
import java.util.Objects;

/**
 * The value of one pricing dimension, set by an answer. Pricing rules read these values, never
 * question ids or labels (Design §5.6).
 */
public sealed interface DimensionValue {

	/** The value as a plain JSON-compatible Java value: Long, String, Boolean or List of String. */
	Object json();

	/** A count from a number question, for example 3 bedrooms. */
	record Count(long value) implements DimensionValue {

		@Override
		public Object json() {
			return value;
		}

	}

	/** A code from a single-choice question, for example {@code villa}. */
	record Code(String value) implements DimensionValue {

		public Code {
			Objects.requireNonNull(value, "value");
		}

		@Override
		public Object json() {
			return value;
		}

	}

	/** A yes or no from a boolean question. */
	record Flag(boolean value) implements DimensionValue {

		@Override
		public Object json() {
			return value;
		}

	}

	/** The codes of a multiple-choice question, in option order, without repeats. */
	record Codes(List<String> values) implements DimensionValue {

		public Codes {
			values = List.copyOf(values);
		}

		@Override
		public Object json() {
			return values;
		}

	}

}
