package com.homeservice.api.pricing;

/**
 * A fact about when the work happens that a surcharge (or another rule) can depend on (Design
 * §5.2: "surcharges for urgent or same-day work, public holidays ... and out-of-hours work").
 * These are not form answers: the module that knows the schedule (scheduling, booking) decides
 * which hold and passes them with the request.
 * <p>
 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/PR, Q6): what makes work
 * urgent, same-day or out of hours (lead time, the market's business hours) is not defined, and
 * distance-zone surcharges are not built: zones have no distance bands yet. The caller asserts
 * the conditions; pricing only applies the configured rules to them.
 */
public enum PriceCondition {

	/** The customer asked for urgent work. */
	URGENT,

	/** The work is on the day it was booked. */
	SAME_DAY,

	/** The work is on a public holiday of the market. */
	PUBLIC_HOLIDAY,

	/** The work is outside the market's business hours. */
	OUT_OF_HOURS

}
