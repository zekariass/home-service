package com.homeservice.api.markets;

import java.util.List;
import java.util.UUID;

/**
 * A coverage zone: a service area of a city.
 *
 * @param id internal ID
 * @param cityId the city it belongs to
 * @param name English reference name
 * @param illustrative whether it is a placeholder rather than a real operating area
 * @param names translated names, ordered by language code
 */
public record CoverageZoneView(UUID id, UUID cityId, String name, boolean illustrative, List<LocalizedName> names) {

	public CoverageZoneView {
		names = List.copyOf(names);
	}

}
