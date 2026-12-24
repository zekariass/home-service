package com.homeservice.api.markets;

import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * A city a market serves.
 *
 * @param id internal ID
 * @param marketId the market it belongs to
 * @param name English reference name
 * @param timeZone IANA time zone
 * @param active whether the market currently serves it
 * @param names translated names, ordered by language code
 */
public record CityView(UUID id, UUID marketId, String name, ZoneId timeZone, boolean active, List<LocalizedName> names) {

	public CityView {
		names = List.copyOf(names);
	}

}
