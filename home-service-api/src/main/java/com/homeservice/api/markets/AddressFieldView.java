package com.homeservice.api.markets;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * One field of a market's address schema.
 *
 * @param key stable key, for example {@code sub_city}
 * @param inputType how the field is entered and what its value is
 * @param required whether an address must have it
 * @param maxLength maximum length of a {@link AddressInputType#TEXT} value; {@code null} otherwise
 * @param labels translated labels, ordered by language code
 */
public record AddressFieldView(String key, AddressInputType inputType, boolean required, @Nullable Integer maxLength,
		List<LocalizedName> labels) {

	public AddressFieldView {
		labels = List.copyOf(labels);
	}

}
