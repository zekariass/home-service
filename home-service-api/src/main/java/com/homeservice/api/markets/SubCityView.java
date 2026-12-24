package com.homeservice.api.markets;

import java.util.List;
import java.util.UUID;

/**
 * A sub-city (kifle ketema) of a city.
 *
 * @param id internal ID
 * @param cityId the city it belongs to
 * @param name English reference name
 * @param names translated names, ordered by language code
 */
public record SubCityView(UUID id, UUID cityId, String name, List<LocalizedName> names) {

	public SubCityView {
		names = List.copyOf(names);
	}

}
