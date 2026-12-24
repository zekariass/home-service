package com.homeservice.api.pricing;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.catalogue.forms.DimensionValue;
import com.homeservice.api.catalogue.forms.PricingDimensions;

import tools.jackson.databind.JsonNode;

/**
 * Pricing dimensions as JSON, for test cases and snapshots: a whole number is a count, a string a
 * code, a boolean a flag, and a list of different strings a code list. Internal to the pricing
 * module.
 */
final class PriceDimensionsJson {

	private static final Pattern CODE = Pattern.compile("[a-z][a-z0-9_]{0,39}");

	private PriceDimensionsJson() {
	}

	/** The dimension value a JSON value stands for, or {@code null} if it stands for none. */
	static @Nullable DimensionValue value(JsonNode node) {
		if (node.isIntegralNumber()) {
			try {
				return new DimensionValue.Count(node.decimalValue().longValueExact());
			}
			catch (ArithmeticException ex) {
				return null;
			}
		}
		if (node.isString()) {
			return CODE.matcher(node.stringValue()).matches() ? new DimensionValue.Code(node.stringValue()) : null;
		}
		if (node.isBoolean()) {
			return new DimensionValue.Flag(node.booleanValue());
		}
		if (node.isArray()) {
			Set<String> codes = new LinkedHashSet<>();
			for (int i = 0; i < node.size(); i++) {
				JsonNode element = node.get(i);
				if (!element.isString() || !CODE.matcher(element.stringValue()).matches()
						|| !codes.add(element.stringValue())) {
					return null;
				}
			}
			return new DimensionValue.Codes(new ArrayList<>(codes));
		}
		return null;
	}

	/** The canonical JSON text of the dimensions, as a snapshot stores them. */
	static String write(PricingDimensions dimensions) {
		return ConfigContent.from(dimensions.json()).json();
	}

	/**
	 * The dimensions a snapshot stored.
	 * @throws IllegalStateException if the text is not dimensions JSON
	 */
	static PricingDimensions read(String json) {
		JsonNode tree = ConfigContent.parse(json).tree();
		Map<String, DimensionValue> values = new TreeMap<>();
		for (String key : tree.propertyNames()) {
			DimensionValue value = value(tree.get(key));
			if (value == null) {
				throw new IllegalStateException("Stored dimension '" + key + "' is not a dimension value");
			}
			values.put(key, value);
		}
		return new PricingDimensions(values);
	}

	/** The canonical JSON text of a line's labels. */
	static String writeLabels(Map<String, String> labels) {
		return ConfigContent.from(labels).json();
	}

	/** The labels a snapshot line stored. */
	static Map<String, String> readLabels(String json) {
		JsonNode tree = ConfigContent.parse(json).tree();
		Map<String, String> labels = new TreeMap<>();
		for (String language : tree.propertyNames()) {
			labels.put(language, tree.get(language).stringValue());
		}
		return labels;
	}

}
