package com.homeservice.api.markets;

import java.util.List;

/**
 * An identity document type the market accepts.
 *
 * @param code stable code, for example {@code FAYDA}
 * @param names translated names, ordered by language code
 */
public record IdTypeView(String code, List<LocalizedName> names) {

	public IdTypeView {
		names = List.copyOf(names);
	}

}
