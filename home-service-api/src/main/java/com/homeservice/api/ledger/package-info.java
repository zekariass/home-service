/**
 * <b>Ledger and payouts</b> module.
 * <p>
 * The double-entry ledger, earnings states, commissions, tips, withholding, payout batches and
 * payout reconciliation (Design §15.2, §10.8). Today it holds the ledger itself (P0.27): the chart
 * of accounts, posting rules, immutable entries, provider earnings with their states, and balance
 * queries. Payout batches and pay statements follow in P1.F.
 * <p>
 * <b>Published API</b>, the only types other modules may use: the types in this package.
 * <ul>
 * <li>{@link com.homeservice.api.ledger.LedgerService}: posts the ledger side of business events
 * (payment received, gateway fee, refund, tip), reverses a transaction as a correction, and
 * answers balance queries.</li>
 * <li>{@link com.homeservice.api.ledger.EarningsService}: records a provider's earning and moves
 * it through its states with the {@link com.homeservice.api.ledger.EarningTransitions transition
 * table}. Every state change posts the matching ledger transaction in the same database
 * transaction.</li>
 * <li>The chart of accounts ({@link com.homeservice.api.ledger.LedgerAccountType}), view records
 * and exceptions.</li>
 * </ul>
 * There is no HTTP API yet: admin balance endpoints wait for staff roles (P0.12).
 * <p>
 * <b>Internal</b>: {@code ledger.persistence} (JDBC data access). The boundary test
 * ({@code ModularityTests}) fails the build when another module uses it.
 */
@ApplicationModule(displayName = "Ledger and payouts")
@NullMarked
package com.homeservice.api.ledger;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
