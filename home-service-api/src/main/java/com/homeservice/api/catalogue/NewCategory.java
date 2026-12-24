package com.homeservice.api.catalogue;

import java.util.List;
import java.util.Objects;

/**
 * A category to create.
 *
 * @param code stable code, lower-case words joined by hyphens, at most 60 characters
 * @param sortOrder display position, from 1
 * @param illustrative whether it is sample data rather than a real offer
 * @param texts its name and description in each language; English is required
 */
public record NewCategory(String code, int sortOrder, boolean illustrative, List<CatalogueText> texts) {

	public NewCategory {
		Objects.requireNonNull(code, "code");
		texts = List.copyOf(texts);
	}

}
