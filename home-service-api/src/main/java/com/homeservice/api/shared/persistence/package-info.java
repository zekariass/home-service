/**
 * Base classes for JPA entities, published to every module as the {@code persistence} named
 * interface.
 * <ul>
 * <li>{@link com.homeservice.api.shared.persistence.MarketScopedEntity}: the base of every
 * business entity. UUIDv7 ID, {@code market_id} scoped to the current market, optimistic-lock
 * version, and UTC creation and update times from the application {@code Clock}.</li>
 * <li>{@link com.homeservice.api.shared.persistence.BaseEntity}: the same without
 * {@code market_id}, only for platform-wide reference data (Design §15.9), such as markets.</li>
 * <li>{@link com.homeservice.api.shared.persistence.UnscopedQuery}: the explicit, reviewed
 * exception for a native query that is not limited to the current market.</li>
 * <li>{@link com.homeservice.api.shared.persistence.ConcurrentChangeConflict}: marks a module's
 * exception that reports a lost race with another transaction, so the API answers it like an
 * optimistic-locking failure.</li>
 * </ul>
 */
@NamedInterface("persistence")
@NullMarked
package com.homeservice.api.shared.persistence;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
