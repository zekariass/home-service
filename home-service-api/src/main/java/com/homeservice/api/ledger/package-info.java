/**
 * <b>Ledger and payouts</b> module.
 * <p>
 * The double-entry ledger, earnings states, commissions, tips, withholding, payout batches and
 * payout reconciliation (Design §15.2, §10.8).
 * <p>
 * Other modules use only the types in this package (and any sub-package marked as a
 * {@link org.springframework.modulith.NamedInterface named interface}). Everything in other
 * sub-packages is internal, and the boundary test ({@code ModularityTests}) fails the build when
 * another module uses it.
 */
@ApplicationModule(displayName = "Ledger and payouts")
package com.homeservice.api.ledger;

import org.springframework.modulith.ApplicationModule;
