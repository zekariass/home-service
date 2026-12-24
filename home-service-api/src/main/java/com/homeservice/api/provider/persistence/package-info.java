/**
 * The provider module's JPA entities, Spring Data repositories and JDBC queries. Internal: other
 * modules get provider data only through the module's published services, as view records.
 * <p>
 * Entities refer to each other by ID, not by association, and every one is market-scoped. The
 * market's provider configuration (settings, requirement sets, skills and certification levels) is
 * seeded by migration and read with {@link com.homeservice.api.provider.persistence.ProviderQueries},
 * which adds {@code market_id} itself, as JDBC queries are not scoped.
 */
@NullMarked
package com.homeservice.api.provider.persistence;

import org.jspecify.annotations.NullMarked;
