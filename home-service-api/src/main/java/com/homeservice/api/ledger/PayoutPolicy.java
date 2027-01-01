package com.homeservice.api.ledger;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The ledger's per-market payout settings that the design and the owner leave open (ledger.yaml
 * PAYOUTS, CONFIGURATION). Every value is ILLUSTRATIVE until the owner sets it.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q6) VERIFYING A PAYOUT METHOD. Placeholder: the fresh
 * step-up, a cooling-off of {@link #ILLUSTRATIVE_COOLING_OFF} (three days) before a new method is
 * used, and the security notice; staff do not verify a method.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q3) MINIMUM PAYOUT. Placeholder: zero, so every provider
 * with a positive amount is paid.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q1) THE APPROVAL THRESHOLD. Placeholder: none; every batch
 * needs a second approver, whatever its total, so there is no setting to read.
 * <p>
 * OPEN-QUESTION: (P1.F2-C, ledger.yaml Q5) THE BANK FILE FORMAT. Placeholder: the one format there
 * is, {@code illustrative-csv} ({@link BankFileFormat}), for every BANK_FILE channel, so there is no
 * setting to read either.
 *
 * @param payoutMethodCoolingOff how long after it is added a payout method is usable
 * @param minimumPayout the smallest amount paid, in the market's currency, at least zero
 * @param payoutInstitutions per payout channel code, the institutions it pays to; a channel with
 * none needs no institution
 */
record PayoutPolicy(Duration payoutMethodCoolingOff, BigDecimal minimumPayout,
		Map<String, List<PayoutInstitution>> payoutInstitutions) {

	/** ILLUSTRATIVE (ledger.yaml Q6): a new payout method is usable three days after it is added. */
	static final Duration ILLUSTRATIVE_COOLING_OFF = Duration.ofDays(3);

	/** Illustrative placeholder for every market until the owner decides. OPEN-QUESTION: see above. */
	static final PayoutPolicy ILLUSTRATIVE = new PayoutPolicy(ILLUSTRATIVE_COOLING_OFF, BigDecimal.ZERO, Map.of());

	PayoutPolicy {
		Objects.requireNonNull(payoutMethodCoolingOff, "payoutMethodCoolingOff");
		Objects.requireNonNull(minimumPayout, "minimumPayout");
		payoutInstitutions = Map.copyOf(payoutInstitutions);
		if (payoutMethodCoolingOff.isNegative()) {
			throw new IllegalArgumentException("Payout method cooling-off must not be negative: " + payoutMethodCoolingOff);
		}
		if (minimumPayout.signum() < 0) {
			throw new IllegalArgumentException("Minimum payout must not be negative: " + minimumPayout);
		}
	}

	/** The institutions a channel pays to; empty when a method on it needs none. */
	List<PayoutInstitution> institutionsOf(String channelCode) {
		return List.copyOf(this.payoutInstitutions.getOrDefault(channelCode, List.of()));
	}

}
