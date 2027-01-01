/**
 * <b>Ledger and payouts</b> module.
 * <p>
 * The double-entry ledger, earnings states, commissions, tips, withholding, payout batches and
 * payout reconciliation (Design §15.2, §10.8). Today it holds the ledger itself (P0.27): the chart
 * of accounts, posting rules, immutable entries, provider earnings with their states, and balance
 * queries; and provider earnings (P1.F1): the dispute window and its release timer, holds,
 * reversals with a second approver, and pay statements; and payouts (P1.F2-1): providers' payout
 * methods, payout batches with a second approver, and the BANK_FILE channel (export and result
 * upload). Transfer channels (dispatch, webhook, status check) follow in P1.F2-2.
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
 * Its {@link com.homeservice.api.ledger.EarningsService#holdForRecord holdForRecord} and
 * {@link com.homeservice.api.ledger.EarningsService#releaseRecordHold releaseRecordHold} let another
 * module's record (fulfilment's unverified check-in) hold a visit's earnings.</li>
 * <li>{@link com.homeservice.api.ledger.EarningAdminService}: earnings in Admin, the staff hold and
 * the reversal with a second approver (ledger.yaml).</li>
 * <li>{@link com.homeservice.api.ledger.ProviderEarningsService}: a provider's own earnings,
 * balances and pay statements, and staff's reading of any provider's statements.</li>
 * <li>{@link com.homeservice.api.ledger.PayoutMethodService}: the market's payout channels and a
 * provider's payout methods (account numbers go in once and only their last four characters come
 * out).</li>
 * <li>{@link com.homeservice.api.ledger.PayoutBatchService}: payout batches: the maker, the
 * checker, the bank file and the bank's result, and a provider's payouts.</li>
 * <li>{@link com.homeservice.api.ledger.EarningStatusChanged}: published after every earning state
 * change; {@link com.homeservice.api.ledger.PayoutBatchStatusChanged},
 * {@link com.homeservice.api.ledger.PayoutItemStatusChanged} and
 * {@link com.homeservice.api.ledger.PayoutMethodAdded} likewise for payouts.</li>
 * <li>The chart of accounts ({@link com.homeservice.api.ledger.LedgerAccountType}), view records
 * and exceptions.</li>
 * </ul>
 * <p>
 * <b>Internal</b>: {@code ledger.persistence} (JDBC data access) and {@code ledger.web} (the HTTP
 * API of ledger.yaml). The boundary test
 * ({@code ModularityTests}) fails the build when another module uses it.
 */
@ApplicationModule(displayName = "Ledger and payouts")
@NullMarked
package com.homeservice.api.ledger;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
