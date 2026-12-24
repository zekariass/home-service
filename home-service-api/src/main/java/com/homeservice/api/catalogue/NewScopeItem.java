package com.homeservice.api.catalogue;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * An inclusion or exclusion to add to a service, or to one of its variants.
 *
 * @param kind included or excluded
 * @param code stable code, unique within the service (or the variant)
 * @param variantCode the variant it applies to, or {@code null} for every variant
 * @param sortOrder display position, from 1
 * @param names its name in each language; English is required
 */
public record NewScopeItem(ScopeItemKind kind, String code, @Nullable String variantCode, int sortOrder,
		List<CatalogueName> names) {

	public NewScopeItem {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(code, "code");
		names = List.copyOf(names);
	}

}
