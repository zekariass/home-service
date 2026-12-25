/**
 * The assignment module's JDBC statements: provider time ({@code provider_time_blocks},
 * {@code provider_work_locks}), search points, request targets and the search log. Internal: other
 * modules reach assignment only through its published services. JDBC is not market-scoped, so every
 * statement binds {@code :marketId} from {@code MarketScope.require()}. PostGIS and range types
 * (the exclusion constraint) are why these tables are reached with JDBC rather than JPA (Design
 * §15.3: "jOOQ or Spring JDBC for PostGIS ... and PostgreSQL-specific features").
 */
@NullMarked
package com.homeservice.api.assignment.persistence;

import org.jspecify.annotations.NullMarked;
