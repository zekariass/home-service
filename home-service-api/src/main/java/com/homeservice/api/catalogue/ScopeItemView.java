package com.homeservice.api.catalogue;

import java.util.List;
import java.util.UUID;

/**
 * Something a service or variant includes or excludes.
 *
 * @param id internal ID
 * @param code stable code
 * @param kind included or excluded
 * @param names translated names, ordered by language
 */
public record ScopeItemView(UUID id, String code, ScopeItemKind kind, List<CatalogueName> names) {

	public ScopeItemView {
		names = List.copyOf(names);
	}

}
