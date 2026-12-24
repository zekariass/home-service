/**
 * Internal to the ledger module: JDBC data access for accounts, transactions, entries and
 * earnings. Plain SQL rather than JPA (Design §15.3): ledger rows are only ever inserted and
 * summed, the balance and immutability rules live in the database (deferred constraint triggers,
 * append-only triggers), and posting relies on {@code INSERT ... ON CONFLICT} for idempotency.
 * Keeping all ledger tables on one data-access path avoids mixing JPA and SQL writes in one
 * transaction.
 * <p>
 * JDBC is not market-scoped by Hibernate, so every statement filters on {@code market_id}, and
 * callers pass {@code MarketScope.require()}.
 */
@NullMarked
package com.homeservice.api.ledger.persistence;

import org.jspecify.annotations.NullMarked;
