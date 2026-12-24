package com.homeservice.api.catalogue;

import java.util.List;
import java.util.UUID;

/**
 * A risk tier (Design §3.2), for example {@code standard} or {@code enhanced-safeguarding}.
 *
 * @param id internal ID
 * @param code stable code
 * @param names translated names, ordered by language
 */
public record RiskTierView(UUID id, String code, List<CatalogueName> names) {

	public RiskTierView {
		names = List.copyOf(names);
	}

}
