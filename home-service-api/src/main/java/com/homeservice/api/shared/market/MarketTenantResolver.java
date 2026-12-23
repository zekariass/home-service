package com.homeservice.api.shared.market;

import java.util.UUID;

import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

/**
 * Tells Hibernate the current market when it opens a session. Market-scoped entities map
 * {@code market_id} as Hibernate's {@code @TenantId}, so Hibernate adds
 * {@code market_id = <current market>} to every query on them and sets it on every insert.
 * <p>
 * Hibernate refuses to open a session without a tenant identifier, and platform reference data
 * must stay readable without a market, so "no market" is the {@link MarketScope#NO_MARKET} ID,
 * which matches no row. Inserts without a market are rejected earlier, by
 * {@code MarketScopedEntity}.
 */
class MarketTenantResolver implements CurrentTenantIdentifierResolver<UUID> {

	@Override
	public UUID resolveCurrentTenantIdentifier() {
		return MarketScope.current().orElse(MarketScope.NO_MARKET);
	}

	/** Spring manages session lifecycles; there are no Hibernate "current sessions" to check. */
	@Override
	public boolean validateExistingCurrentSessions() {
		return false;
	}

	/** No market sees every market's rows. Cross-market reads go through jOOQ or per-market scopes. */
	@Override
	public boolean isRoot(UUID tenantId) {
		return false;
	}

}
