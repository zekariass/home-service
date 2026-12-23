package com.homeservice.api.markets;

import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * A market's configuration, as other modules see it.
 *
 * @param id internal ID, the {@code market_id} of market-scoped rows
 * @param code ISO 3166-1 alpha-2 code, for example {@code ET}
 * @param name English reference name
 * @param defaultCurrency the market's currency
 * @param languages supported languages, ordered by code
 * @param timeZone IANA time zone
 * @param active whether the market is live
 */
public record MarketView(UUID id, String code, String name, CurrencyView defaultCurrency, List<LanguageView> languages,
		ZoneId timeZone, boolean active) {

	public MarketView {
		languages = List.copyOf(languages);
	}

}
