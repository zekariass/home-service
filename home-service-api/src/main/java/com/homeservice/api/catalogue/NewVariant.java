package com.homeservice.api.catalogue;

import java.util.List;
import java.util.Objects;

/**
 * A variant to add to a service.
 *
 * @param code stable code, unique within the service
 * @param sortOrder display position, from 1
 * @param texts its name and description in each language; English is required
 */
public record NewVariant(String code, int sortOrder, List<CatalogueText> texts) {

	public NewVariant {
		Objects.requireNonNull(code, "code");
		texts = List.copyOf(texts);
	}

}
