package com.homeservice.api.ledger;

/**
 * The period a pay statement covers (Design §7.5: "a pay statement for each period"), in the
 * market's time zone.
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q6) the period is not decided (Design §10.8: payouts "for
 * example weekly or monthly"). The ILLUSTRATIVE placeholder is the only value, the calendar month,
 * so a statement's boundaries never change. Adding another kind needs the date it takes effect,
 * so that it applies only to periods that start after it (ledger.yaml, STABLE PERIODS).
 */
public enum PayStatementPeriod {

	/** From the first to the last day of a calendar month, in the market's time zone. */
	CALENDAR_MONTH

}
