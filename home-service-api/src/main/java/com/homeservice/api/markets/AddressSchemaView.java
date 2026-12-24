package com.homeservice.api.markets;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.homeservice.api.markets.AddressViolation.Problem;

/**
 * A market's address schema (Design §13.1, §13.2): its address fields in display order.
 *
 * @param fields the fields, in display order
 */
public record AddressSchemaView(List<AddressFieldView> fields) {

	public AddressSchemaView {
		fields = List.copyOf(fields);
		Set<String> keys = new HashSet<>();
		fields.forEach(field -> {
			if (!keys.add(field.key())) {
				throw new IllegalArgumentException("Duplicate address field " + field.key());
			}
		});
	}

	public Optional<AddressFieldView> field(String key) {
		return fields.stream().filter(field -> field.key().equals(key)).findFirst();
	}

	/**
	 * Checks the form of an address, given as field values by key: required fields present and not
	 * blank, no unknown fields, text within its maximum length, a map pin of the form
	 * {@code "latitude,longitude"}, and city and sub-city values that are IDs. Whether those IDs
	 * name an active city and one of its sub-cities, and whether the pin is in a coverage zone, is
	 * for the caller to check through {@link MarketService} and {@link CoverageService}.
	 * @return the violations, in field order; empty if the address fits
	 */
	public List<AddressViolation> validate(Map<String, String> values) {
		List<AddressViolation> violations = new ArrayList<>();
		for (AddressFieldView field : fields) {
			String value = values.get(field.key());
			if (value == null || value.isBlank()) {
				if (field.required()) {
					violations.add(new AddressViolation(field.key(), Problem.MISSING));
				}
				continue;
			}
			problemWith(field, value).ifPresent(problem -> violations.add(new AddressViolation(field.key(), problem)));
		}
		values.keySet().stream()
			.filter(key -> field(key).isEmpty())
			.sorted()
			.forEach(key -> violations.add(new AddressViolation(key, Problem.UNKNOWN_FIELD)));
		return violations;
	}

	private static Optional<Problem> problemWith(AddressFieldView field, String value) {
		return switch (field.inputType()) {
			case LOCATION -> {
				try {
					GeoPoint.parse(value);
					yield Optional.empty();
				}
				catch (InvalidGeoPointException ex) {
					yield Optional.of(Problem.INVALID_VALUE);
				}
			}
			case CITY, SUB_CITY -> isUuid(value) ? Optional.empty() : Optional.of(Problem.INVALID_VALUE);
			case TEXT -> (field.maxLength() != null && value.codePointCount(0, value.length()) > field.maxLength())
					? Optional.of(Problem.TOO_LONG) : Optional.empty();
		};
	}

	private static boolean isUuid(String value) {
		try {
			return UUID.fromString(value).toString().equals(value.toLowerCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

}
