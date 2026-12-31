/**
 * Fulfilment's internal persistence: the visit, check-in, visit alert and GPS fix entities with their
 * Spring Data repositories (market-scoped through Hibernate's tenant ID), and the JDBC statements of
 * the wrong-attempt counts, the attendance, the staff notes, the Idempotency-Keys and the PostGIS
 * distance, each binding {@code :marketId}.
 */
@NullMarked
package com.homeservice.api.fulfilment.persistence;

import org.jspecify.annotations.NullMarked;
