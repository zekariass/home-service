package com.homeservice.api.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;

/**
 * The ledger's per-market settings that the design leaves open: the withholding rate on provider
 * pay and the hold before an earning becomes available.
 * <p>
 * OPEN-QUESTION: (P0.27 pull request, open questions 1 and 2) Design §10.8 says withholding tax is
 * "configured per market where legally required (Section 19)" and that earnings stay pending
 * "in a dispute window", but neither the rate, its rounding, nor the window is decided (D1, D6
 * and the tax advisor; P1.F1 owns the dispute window). Until they are, every market uses
 * {@link #ILLUSTRATIVE}: no withholding and no hold. These are placeholders, not business rules.
 * <p>
 * The <em>shape</em> of withholding is a placeholder too: a flat rate times the gross pay of each
 * earning, rounded once. The employment model (D1) may instead need PAYE-style bands, thresholds,
 * exemptions or aggregation per pay period, which would replace {@link #withholdingOn}, not just
 * its rate.
 * Configure real values per market under {@code homeservice.ledger.markets.<market id>}.
 *
 * @param withholdingRate the share of gross pay withheld as tax, at least 0 and below 1
 * @param withholdingRounding how the withheld amount is rounded to the currency's minor unit;
 * required when the rate is above zero, because there is no default rounding mode
 * @param earningsHoldPeriod how long after the work is completed an earning stays pending
 */
record LedgerPolicy(BigDecimal withholdingRate, @Nullable RoundingMode withholdingRounding,
		Duration earningsHoldPeriod) {

	/**
	 * Illustrative placeholder for every market until the owner decides: no withholding (rate 0)
	 * and no hold (zero). OPEN-QUESTION: see the class comment.
	 */
	static final LedgerPolicy ILLUSTRATIVE = new LedgerPolicy(BigDecimal.ZERO, null, Duration.ZERO);

	LedgerPolicy {
		Objects.requireNonNull(withholdingRate, "withholdingRate");
		Objects.requireNonNull(earningsHoldPeriod, "earningsHoldPeriod");
		if (withholdingRate.signum() < 0 || withholdingRate.compareTo(BigDecimal.ONE) >= 0) {
			throw new IllegalArgumentException("Withholding rate must be at least 0 and below 1: " + withholdingRate);
		}
		if (withholdingRate.signum() > 0 && withholdingRounding == null) {
			throw new IllegalArgumentException(
					"A withholding rate above zero needs a rounding mode: there is no default rounding");
		}
		if (earningsHoldPeriod.isNegative()) {
			throw new IllegalArgumentException("Earnings hold period must not be negative: " + earningsHoldPeriod);
		}
	}

	/**
	 * The tax withheld from {@code gross}: gross times the rate, rounded once to the currency's
	 * minor unit with the configured mode. Zero when the rate is zero.
	 */
	Money withholdingOn(Money gross, CurrencyDefinition currency) {
		if (this.withholdingRate.signum() == 0) {
			return Money.zero(gross.currency());
		}
		RoundingMode mode = Objects.requireNonNull(this.withholdingRounding, "withholdingRounding");
		return gross.multipliedBy(this.withholdingRate).round(MoneyRounding.toMinorUnit(currency, mode));
	}

	/** When an earning for work completed at {@code workCompletedAt} leaves its hold. */
	Instant availableAt(Instant workCompletedAt) {
		return workCompletedAt.plus(this.earningsHoldPeriod);
	}

}
