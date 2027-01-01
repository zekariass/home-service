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
 * and the tax advisor). Until they are, every market uses {@link #ILLUSTRATIVE}: no withholding
 * and a hold of three days. These are placeholders, not business rules.
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q1) THE LENGTH OF THE DISPUTE WINDOW. Neither the design
 * nor the owner sets it. The placeholder is {@link #ILLUSTRATIVE_HOLD_PERIOD}, three days, which
 * covers support's illustrative 48-hour guarantee-claim window: the window must be at least the
 * market's claim window, or an earning could be released before a claim about its visit can
 * arrive (V0-C Q13, accepted: unreleased pay is held while a claim is open). Support has no claim
 * window setting yet, so this is not checked at start-up (Follow-ups).
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q6) THE PAY STATEMENT PERIOD. Design §10.8 gives payouts
 * "for example weekly or monthly". The placeholder is {@link PayStatementPeriod#CALENDAR_MONTH} in
 * the market's time zone, the only period there is, so a statement period never changes and a
 * CLOSED statement keeps its boundaries. A second kind of period must apply only to periods that
 * start after it takes effect (ledger.yaml, STABLE PERIODS).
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
 * @param earningsHoldPeriod how long after the work is completed an earning stays pending (the
 * dispute window)
 * @param payStatementPeriod the period of a pay statement
 */
record LedgerPolicy(BigDecimal withholdingRate, @Nullable RoundingMode withholdingRounding,
		Duration earningsHoldPeriod, PayStatementPeriod payStatementPeriod) {

	/** ILLUSTRATIVE (ledger.yaml Q1): the dispute window of a market that sets none. */
	static final Duration ILLUSTRATIVE_HOLD_PERIOD = Duration.ofDays(3);

	/**
	 * Illustrative placeholder for every market until the owner decides: no withholding (rate 0), a
	 * hold of three days and calendar-month statements. OPEN-QUESTION: see the class comment.
	 */
	static final LedgerPolicy ILLUSTRATIVE = new LedgerPolicy(BigDecimal.ZERO, null, ILLUSTRATIVE_HOLD_PERIOD,
			PayStatementPeriod.CALENDAR_MONTH);

	LedgerPolicy(BigDecimal withholdingRate, @Nullable RoundingMode withholdingRounding, Duration earningsHoldPeriod) {
		this(withholdingRate, withholdingRounding, earningsHoldPeriod, PayStatementPeriod.CALENDAR_MONTH);
	}

	LedgerPolicy {
		Objects.requireNonNull(withholdingRate, "withholdingRate");
		Objects.requireNonNull(earningsHoldPeriod, "earningsHoldPeriod");
		Objects.requireNonNull(payStatementPeriod, "payStatementPeriod");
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
