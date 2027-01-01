package com.homeservice.api.markets;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A market of this cell as staff see it, in any status (markets.yaml AdminMarket), with the
 * currency, languages (in display order) and time zone of its configuration.
 */
public record AdminMarketView(UUID id, String code, String name, MarketStatus status, String defaultCurrency,
		List<String> languages, String defaultLanguage, String timeZone, @Nullable Instant liveSince,
		@Nullable UUID pendingGoLiveRequestId, Instant createdAt, @Nullable UUID createdBy) {

	public AdminMarketView {
		languages = List.copyOf(languages);
	}

}
