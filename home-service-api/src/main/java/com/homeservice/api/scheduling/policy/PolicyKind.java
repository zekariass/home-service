package com.homeservice.api.scheduling.policy;

/**
 * The kinds of policy (Design §5.1): each is one versioned config type, named
 * {@link #typeName()}, with its own content format (schema version 1) described below.
 * <p>
 * <b>Common parts.</b> Amounts and percentages are decimal strings, never JSON numbers, for
 * example {@code "50"} or {@code "200.00"}. Durations are ISO-8601 strings, for example
 * {@code "PT24H"}. A policy that charges or refunds money has:
 * <ul>
 * <li>{@code currency}: the ISO 4217 code its fixed amounts are in, which must also be the
 * currency of every price it is evaluated against;</li>
 * <li>{@code rounding}: {@code {"mode": "HALF_UP", "increment": "0.01"}}, how a percentage of an
 * amount is rounded: a {@link java.math.RoundingMode} other than {@code UNNECESSARY}, and a
 * positive step that is a multiple of the currency's minor unit (for example {@code "1"} to round
 * to whole birr).</li>
 * </ul>
 * A <b>charge</b> is one of {@code {"type": "FREE"}}, {@code {"type": "NOT_ALLOWED"}},
 * {@code {"type": "PERCENTAGE_OF_PRICE", "percent": "50"}} (0 to 100) or
 * {@code {"type": "FIXED", "amount": "200.00"}}. A percentage fee never exceeds the price it is
 * taken from, even when rounding to a coarse step would push it past. Unknown properties are
 * refused, so a typo cannot pass silently.
 * <p>
 * The currency must be configured and be the market's, and the rounding step and fixed amounts
 * must fit its decimal places. Every duration is at most 3660 days, a technical bound.
 */
public enum PolicyKind {

	/**
	 * Cancelling an occurrence: {@code currency}, {@code rounding}, {@code tiers} and
	 * {@code afterStart}.
	 * <p>
	 * {@code tiers} is a list of {@code {"minNotice": "PT24H", "charge": {...},
	 * "providerCompensated": false}}, ordered by {@code minNotice} from longest to shortest, the last
	 * one {@code "PT0S"}, so every notice is covered. The notice is the elapsed time from now to the
	 * occurrence's start. The tier that applies is the first whose {@code minNotice} the notice
	 * reaches: <b>a notice of exactly {@code minNotice} gets that tier</b>, so with tiers of
	 * {@code PT24H} and {@code PT0S}, cancelling exactly 24 hours before gets the 24-hour tier and
	 * cancelling one nanosecond later gets the other. {@code afterStart} ({@code {"charge": {...},
	 * "providerCompensated": false}}) applies once the start has passed.
	 * <p>
	 * {@code providerCompensated} says whether the assigned provider is owed their late-cancellation
	 * share for this window. The share itself is a pay rule (Design §10.8, P0.24), kept out of the
	 * policy so that a customer price or discount never changes provider pay. It must be
	 * {@code false} for a {@code NOT_ALLOWED} charge, because then there is no cancellation to
	 * compensate. That does <em>not</em> mean the provider goes unpaid when the visit cannot happen
	 * at or after the start: a customer who denies access or is absent (Design §7.5) is a visit-day
	 * exception handled by fulfilment and the pay rules (P1.E1), not a cancellation under this
	 * policy.
	 * <p>
	 * Example (illustrative values only): <pre>{@code
	 * {"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
	 *  "tiers": [
	 *    {"minNotice": "PT24H", "charge": {"type": "FREE"}, "providerCompensated": false},
	 *    {"minNotice": "PT0S", "charge": {"type": "PERCENTAGE_OF_PRICE", "percent": "50"},
	 *     "providerCompensated": true}],
	 *  "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
	 * }</pre>
	 */
	CANCELLATION("scheduling.cancellation-policy"),

	/** Rescheduling an occurrence: the same format and rules as {@link #CANCELLATION}. */
	RESCHEDULING("scheduling.rescheduling-policy"),

	/**
	 * Refunds (Design §10.7): {@code currency}, {@code rounding} and {@code cases}, an object with
	 * one rule for every {@link RefundCase}, of a type that case allows ({@link
	 * RefundCase#allowedRules()}): {@code {"rule": "FULL"}}, {@code {"rule": "NONE"}},
	 * {@code {"rule": "PERCENTAGE_OF_PAID", "percent": "50"}}, {@code {"rule":
	 * "PAID_MINUS_CHARGE"}} (what was paid less the charge the cancellation or rescheduling policy
	 * set) or {@code {"rule": "PRO_RATA"}} (the uncovered share of the period, for a placement's gap
	 * in cover). See {@link RefundRuleType}.
	 */
	REFUND("scheduling.refund-policy"),

	/**
	 * Overtime extensions (Design §6.6): {@code {"step": "PT30M", "maximumPerOccurrence":
	 * "PT2H"}}. An extension must be a positive multiple of {@code step}, and the extensions of one
	 * occurrence together at most {@code maximumPerOccurrence} ({@code "PT0S"} allows none). The
	 * step is at least one minute, and the maximum is a whole number of steps. There is no
	 * "unlimited": a policy states a maximum. The extra time is priced by the pricing rules, not
	 * here, and the customer always approves it.
	 */
	OVERTIME("scheduling.overtime-policy"),

	/**
	 * Placement replacement (Design §4.2): {@code currency}, {@code rounding}, {@code trialDays} (a
	 * whole number of days, 0 or more), {@code replacementWithin} (how long operations have to find
	 * a replacement, a duration) and {@code afterTrial} (the charge for a replacement the customer
	 * asks for once the trial is over, as a percentage of the monthly fee or a fixed fee). During the
	 * trial a replacement is free, as Design §4.2 requires. The trial runs from the placement's
	 * start for {@code trialDays} calendar days in the service location's time zone, and ends at
	 * the same local time: a request exactly then is after the trial.
	 */
	REPLACEMENT("scheduling.replacement-policy");

	private final String typeName;

	PolicyKind(String typeName) {
		this.typeName = typeName;
	}

	/**
	 * The config type's name, as stored in a
	 * {@link com.homeservice.api.administration.versioning.ConfigVersionRef#type()}.
	 */
	public String typeName() {
		return this.typeName;
	}

}
