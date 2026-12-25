package com.homeservice.api.booking;

import java.util.List;
import java.util.Objects;

import com.homeservice.api.catalogue.CatalogueName;

/**
 * Something an offer version includes or excludes, copied from the catalogue's service and variant
 * when the version was made, so later catalogue changes never alter a sent offer.
 *
 * @param code the scope item's catalogue code
 * @param names its names, by language
 */
public record ScopeItem(String code, List<CatalogueName> names) {

	public ScopeItem {
		Objects.requireNonNull(code, "code");
		names = List.copyOf(names);
	}

}
