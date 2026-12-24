package com.homeservice.api.catalogue;

import java.util.List;
import java.util.UUID;

/**
 * A variant of a service.
 *
 * @param id internal ID
 * @param code stable code, for example {@code deep}
 * @param texts names and descriptions, ordered by language
 * @param scope what this variant includes and excludes in addition to the service, in display
 * order
 */
public record VariantView(UUID id, String code, List<CatalogueText> texts, List<ScopeItemView> scope) {

	public VariantView {
		texts = List.copyOf(texts);
		scope = List.copyOf(scope);
	}

	public List<ScopeItemView> inclusions() {
		return scope.stream().filter(item -> item.kind() == ScopeItemKind.INCLUDED).toList();
	}

	public List<ScopeItemView> exclusions() {
		return scope.stream().filter(item -> item.kind() == ScopeItemKind.EXCLUDED).toList();
	}

}
