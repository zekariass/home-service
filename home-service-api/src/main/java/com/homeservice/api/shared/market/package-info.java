/**
 * Market scoping (Design §15.9), published to every module as the {@code market} named interface.
 * <p>
 * Every business table carries a {@code market_id}, and its entity extends
 * {@link com.homeservice.api.shared.persistence.MarketScopedEntity}. Work runs inside a
 * {@link com.homeservice.api.shared.market.MarketScope}, the current market, and Hibernate then
 * scopes every query on those entities to that market and stamps it on every insert.
 * <p>
 * <b>Where the current market comes from.</b>
 * <ul>
 * <li>API requests: the {@value com.homeservice.api.shared.market.MarketScopeFilter#HEADER}
 * request header, a market code such as {@code ET}, resolved through
 * {@link com.homeservice.api.shared.market.MarketLookup}. A request without the header has no
 * market. This is a provisional seam: P0.12 (identity and access) replaces it with the market the
 * authenticated user is permitted to act in.</li>
 * <li>Jobs, event handlers and tests: {@code MarketScope.run(marketId, ...)} or
 * {@code MarketScope.call(marketId, ...)}, entered before the transaction starts.</li>
 * </ul>
 * <b>Hibernate only.</b> Scoping is applied by Hibernate, so native SQL, jOOQ and
 * {@code JdbcClient} queries are not scoped: they must filter on
 * {@code market_id = MarketScope.require()} themselves.
 */
@NamedInterface("market")
@NullMarked
package com.homeservice.api.shared.market;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
