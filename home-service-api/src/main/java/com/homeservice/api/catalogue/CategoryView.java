package com.homeservice.api.catalogue;

import java.util.List;
import java.util.UUID;

/**
 * A service category.
 *
 * @param id internal ID
 * @param code stable code, for example {@code cleaning}
 * @param illustrative whether it is sample data rather than a real offer
 * @param active whether customers see it
 * @param texts names and descriptions, ordered by language
 */
public record CategoryView(UUID id, String code, boolean illustrative, boolean active, List<CatalogueText> texts) {

	public CategoryView {
		texts = List.copyOf(texts);
	}

}
