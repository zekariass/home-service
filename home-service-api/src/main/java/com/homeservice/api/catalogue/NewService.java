package com.homeservice.api.catalogue;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A service to create.
 *
 * @param code stable code, lower-case words joined by hyphens, at most 60 characters; also the key
 * of its form versions, so it never changes
 * @param categoryCode the category it belongs to
 * @param riskTierCode its risk tier (Design §3.2)
 * @param models the models it allows, at least one
 * @param sortOrder display position within its category, from 1
 * @param illustrative whether it is sample data rather than a real offer
 * @param texts its name and description in each language; English is required
 */
public record NewService(String code, String categoryCode, String riskTierCode, Set<ServiceModel> models,
		int sortOrder, boolean illustrative, List<CatalogueText> texts) {

	public NewService {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(categoryCode, "categoryCode");
		Objects.requireNonNull(riskTierCode, "riskTierCode");
		models = Set.copyOf(models);
		texts = List.copyOf(texts);
	}

}
