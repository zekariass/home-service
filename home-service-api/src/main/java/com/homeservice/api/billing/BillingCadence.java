package com.homeservice.api.billing;

import com.homeservice.api.scheduling.agreement.AgreementKind;

/**
 * How a billing schedule divides an agreement into invoiced periods (Design §4.3: "one for a
 * one-time order, one per cycle for a plan, one per month for a placement").
 */
public enum BillingCadence {

	/** One invoice: a one-time order. */
	SINGLE,

	/** One invoice per cycle of a fixed number of days: a recurring plan. */
	CYCLE,

	/** One invoice per calendar month: a placement. */
	MONTH;

	/** The cadence of an agreement of this kind. */
	public static BillingCadence of(AgreementKind kind) {
		return switch (kind) {
			case ONE_TIME_ORDER -> SINGLE;
			case RECURRING_PLAN -> CYCLE;
			case PLACEMENT -> MONTH;
		};
	}

}
