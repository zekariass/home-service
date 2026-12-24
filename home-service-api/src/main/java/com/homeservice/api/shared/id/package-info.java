/**
 * Internal IDs (Design §15.9): globally unique, time-ordered UUIDv7 values, published to every
 * module as the {@code id} named interface.
 * <p>
 * Entities get their ID from Hibernate's built-in version 7 generator through
 * {@link com.homeservice.api.shared.persistence.BaseEntity}; code that needs an ID outside an
 * entity (an event, an idempotency key) calls {@link com.homeservice.api.shared.id.UuidV7#next()}.
 * Never use {@code UUID.randomUUID()} for a stored ID. Customer-facing references are a separate
 * thing: see {@code shared.reference}.
 */
@NamedInterface("id")
@NullMarked
package com.homeservice.api.shared.id;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
