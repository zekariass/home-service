package com.homeservice.api.catalogue.forms;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The pricing dimensions a set of valid answers gives (Design §5.6), by dimension key, in key
 * order. Only shown, answered questions with a dimension contribute. They come from the logic
 * layer of the form alone, so a reworded or translated form gives the same dimensions for the
 * same answers.
 */
public record PricingDimensions(Map<String, DimensionValue> values) {

	public PricingDimensions {
		values = Collections.unmodifiableMap(new TreeMap<>(values));
	}

	public static PricingDimensions none() {
		return new PricingDimensions(Map.of());
	}

	public Optional<DimensionValue> get(String key) {
		return Optional.ofNullable(values.get(key));
	}

	/** The dimensions as plain JSON-compatible Java values, in key order. */
	public Map<String, Object> json() {
		Map<String, Object> json = new LinkedHashMap<>();
		values.forEach((key, value) -> json.put(key, value.json()));
		return json;
	}

}
