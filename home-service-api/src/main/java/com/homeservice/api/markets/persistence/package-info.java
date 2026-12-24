/**
 * The markets module's JPA entities and Spring Data repositories. Internal: other modules never
 * see these types (the boundary test fails the build if they do); they get the module's data
 * through {@link com.homeservice.api.markets.MarketService} as view records.
 * <p>
 * Currencies, languages and markets are platform reference data and are not market-scoped.
 * {@link com.homeservice.api.markets.persistence.CityEntity} is market-scoped, the example every
 * business entity follows.
 */
@NullMarked
package com.homeservice.api.markets.persistence;

import org.jspecify.annotations.NullMarked;
