package com.homeservice.api.catalogue;

import java.util.List;
import java.util.UUID;

/**
 * A service with everything customers see about it except its form ({@link ServiceForms}).
 *
 * @param id internal ID
 * @param code stable code; also its form's configuration key
 * @param categoryCode its category
 * @param riskTier its risk tier
 * @param models the models it allows, in {@link ServiceModel} order
 * @param illustrative whether it is sample data rather than a real offer
 * @param active whether customers see it
 * @param texts names and descriptions, ordered by language
 * @param variants its active variants, in display order
 * @param scope what every variant includes and excludes, in display order
 * @param zoneIds the active coverage zones it is available in, ordered by ID
 */
public record ServiceView(UUID id, String code, String categoryCode, RiskTierView riskTier, List<ServiceModel> models,
		boolean illustrative, boolean active, List<CatalogueText> texts, List<VariantView> variants,
		List<ScopeItemView> scope, List<UUID> zoneIds) {

	public ServiceView {
		models = List.copyOf(models);
		texts = List.copyOf(texts);
		variants = List.copyOf(variants);
		scope = List.copyOf(scope);
		zoneIds = List.copyOf(zoneIds);
	}

	public List<ScopeItemView> inclusions() {
		return scope.stream().filter(item -> item.kind() == ScopeItemKind.INCLUDED).toList();
	}

	public List<ScopeItemView> exclusions() {
		return scope.stream().filter(item -> item.kind() == ScopeItemKind.EXCLUDED).toList();
	}

}
