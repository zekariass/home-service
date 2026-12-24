package com.homeservice.api.scheduling.policy;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;

/**
 * What a refund is calculated from.
 *
 * @param paid what the customer paid for the occurrence or period, not negative
 * @param charge the charge that applied to the action, for {@link RefundRuleType#PAID_MINUS_CHARGE}
 * (zero if none), in the same currency
 * @param coverGap the gap in cover, for {@link RefundRuleType#PRO_RATA}
 */
public record RefundBasis(Money paid, Money charge, @Nullable CoverGap coverGap) {

	public RefundBasis {
		Objects.requireNonNull(paid, "paid");
		Objects.requireNonNull(charge, "charge");
		if (!paid.currency().equals(charge.currency())) {
			throw new CurrencyMismatchException(paid.currency(), charge.currency());
		}
		if (paid.isNegative() || charge.isNegative()) {
			throw new IllegalArgumentException("Paid amount and charge must not be negative");
		}
	}

	/** A refund of what was paid, with no charge and no cover gap. */
	public static RefundBasis ofPaid(Money paid) {
		return new RefundBasis(paid, Money.zero(paid.currency()), null);
	}

	/** The same basis with the charge that applied. */
	public RefundBasis withCharge(Money charge) {
		return new RefundBasis(this.paid, charge, this.coverGap);
	}

	/** The same basis with a gap in cover. */
	public RefundBasis withCoverGap(int uncoveredUnits, int periodUnits) {
		return new RefundBasis(this.paid, this.charge, new CoverGap(uncoveredUnits, periodUnits));
	}

	/**
	 * A gap in a placement's cover, in whole units of the billing period (for example days of a
	 * month, or shifts).
	 *
	 * @param uncoveredUnits the units without cover, from 0 to {@code periodUnits}
	 * @param periodUnits the units in the period paid for, at least 1
	 */
	public record CoverGap(int uncoveredUnits, int periodUnits) {

		public CoverGap {
			if (periodUnits < 1 || uncoveredUnits < 0 || uncoveredUnits > periodUnits) {
				throw new IllegalArgumentException("A cover gap needs 0 <= uncovered <= period and period >= 1: "
						+ uncoveredUnits + " of " + periodUnits);
			}
		}

	}

}
