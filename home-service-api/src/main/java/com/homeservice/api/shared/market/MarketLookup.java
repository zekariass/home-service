package com.homeservice.api.shared.market;

import java.util.Optional;
import java.util.UUID;

/**
 * Resolves a market code (ISO 3166-1 alpha-2, for example {@code ET}) to the market's ID, for the
 * request filter. The markets module implements it, so the shared kernel does not depend on it.
 */
public interface MarketLookup {

	/** The ID of the market with this code, active or not, if it exists. */
	Optional<UUID> findMarketId(String code);

}
