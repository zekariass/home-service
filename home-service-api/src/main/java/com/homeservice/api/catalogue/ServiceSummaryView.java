package com.homeservice.api.catalogue;

import java.util.List;
import java.util.UUID;

/**
 * A service, as listed.
 *
 * @param id internal ID
 * @param code stable code, for example {@code house-cleaning}; also its form's configuration key
 * @param categoryCode its category
 * @param riskTierCode its risk tier
 * @param models the models it allows, in {@link ServiceModel} order
 * @param illustrative whether it is sample data rather than a real offer
 * @param texts names and descriptions, ordered by language
 */
public record ServiceSummaryView(UUID id, String code, String categoryCode, String riskTierCode,
		List<ServiceModel> models, boolean illustrative, List<CatalogueText> texts) {

	public ServiceSummaryView {
		models = List.copyOf(models);
		texts = List.copyOf(texts);
	}

}
