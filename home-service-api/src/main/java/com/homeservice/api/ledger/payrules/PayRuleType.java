package com.homeservice.api.ledger.payrules;

/**
 * The fixed set of pay-rule types (Design §10.8, §7.5), in the spirit of Design §5.6: a small set
 * of rule types combined in a defined order, not a formula language. New types are added by
 * engineering.
 * <p>
 * <b>Pay book content</b> (config type {@code ledger.pay-book}, schema version 1). Amounts,
 * rates, percentages and multipliers are decimal strings, never JSON numbers, for example
 * {@code "60.00"} or {@code "1.5"}. Unknown properties are refused, so a typo cannot pass
 * silently.
 * <ul>
 * <li>{@code currency}: the ISO 4217 code of every amount in the pay book, and of the pay it
 * produces. It must be the market's currency.</li>
 * <li>{@code rounding}: {@code {"mode": "HALF_UP", "increment": "0.01"}}, how each pay line is
 * rounded: a {@link java.math.RoundingMode} other than {@code UNNECESSARY}, and a positive step
 * that is a multiple of the currency's minor unit (for example {@code "1"} for UGX). Every
 * fixed amount (shift rate, per job, allowance) must be a multiple of the increment.</li>
 * <li>{@code paidTime}: {@code {"step": "PT15M", "mode": "UP"}}, how the elapsed time of the work
 * is rounded before an hourly rate is applied: a step of whole minutes from {@code PT1M} to
 * {@code PT24H}, and a rounding mode. Required when the pay book has an {@link #HOURLY_RATE}
 * rule, refused otherwise.</li>
 * <li>{@code rules}: the list of rules, in the order that decides which one applies (see the
 * package documentation). Each rule is {@code {"id": "standard-hourly", "type": "HOURLY_RATE",
 * ..., "when": {...}}}: an ID in lower-case kebab case, unique in the pay book and recorded on
 * every pay line it produces; a type from this enum with that type's own properties; and
 * optional conditions.</li>
 * </ul>
 * <b>Conditions</b> ({@code when}, optional; a rule without it matches every assignment) are any
 * of {@code jobTypes}, {@code skills} and {@code certificationLevels}, each a non-empty list of
 * codes. A rule matches when every condition given lists the assignment's
 * {@link PayFacts#jobType() job type}, {@link PayFacts#skill() skill} or
 * {@link PayFacts#certificationLevel() certification level}. An assignment without a
 * certification level matches no {@code certificationLevels} condition.
 * <p>
 * Example (illustrative values only, decision D1 is open): <pre>{@code
 * {"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
 *  "paidTime": {"step": "PT15M", "mode": "UP"},
 *  "rules": [
 *    {"id": "senior-hourly", "type": "HOURLY_RATE", "rate": "80.00",
 *     "when": {"certificationLevels": ["level-2"]}},
 *    {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
 *    {"id": "public-holiday", "type": "HOLIDAY_MULTIPLIER", "multiplier": "1.5"},
 *    {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"},
 *    {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "50",
 *     "basis": "BASE_PAY"}]}
 * }</pre>
 */
public enum PayRuleType {

	/**
	 * Base pay: {@code rate} per hour of paid time. Paid time is the elapsed time from the start
	 * to the end (instants, so a daylight-saving change is counted as it really passed), rounded
	 * to the pay book's {@code paidTime} step. The amount is rate x paid seconds / 3600, rounded
	 * once.
	 */
	HOURLY_RATE(Stage.BASE),

	/** Base pay: a fixed {@code amount} per shift, whatever its length (placements, shifts). */
	SHIFT_RATE(Stage.BASE),

	/** Base pay: a fixed {@code amount} per job (visits). */
	PER_JOB(Stage.BASE),

	/**
	 * Base pay where a market's model is a commission (Design §10.8): the platform keeps
	 * {@code percent} (0 to 100) of the {@link PayFacts#commissionableAmount() commissionable
	 * amount}, and the provider is paid the rest, rounded once. The only rule type that reads an
	 * amount from outside the pay book; an evaluation without that fact fails.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 10):
	 * {@code percent} is read as the platform's share, not the provider's; the owner confirms the
	 * direction.
	 */
	COMMISSION_PERCENTAGE(Stage.BASE),

	/**
	 * Holiday premium: when the work starts on a public holiday, the base pay times
	 * ({@code multiplier} - 1), with a multiplier of at least 1, for example {@code "1.5"}. It
	 * applies to the base pay only, not to allowances. The first matching one applies. The premium
	 * is the already rounded base line times (multiplier - 1), rounded once more, not one rounding
	 * of the raw base times the multiplier.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 11): base pay
	 * only or allowances too; the first matching multiplier or the highest; on the rounded or the
	 * raw base. All three are decided here provisionally and need the owner's confirmation.
	 */
	HOLIDAY_MULTIPLIER(Stage.HOLIDAY),

	/**
	 * A fixed {@code amount} per job, for example a transport allowance (Design §7.5). Every
	 * matching allowance applies, in the pay book's order.
	 */
	ALLOWANCE(Stage.ALLOWANCE),

	/**
	 * When the customer cancels late or denies access (Design §7.5), the provider receives
	 * {@code percent} (0 to 100) of the pay the job would have earned for its scheduled period.
	 * {@code basis} says which pay: {@code BASE_PAY} (base pay and holiday premium) or
	 * {@code BASE_PAY_AND_ALLOWANCES} (everything the job would have paid). Whether a
	 * cancellation is late is decided by the cancellation policy (P0.22's
	 * {@code providerCompensated}), not here. The first matching one applies, and it replaces every
	 * other line: the provider is paid the share, not the work.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 16): that the
	 * share replaces the other lines, and that its basis is one of these two, is decided here
	 * provisionally.
	 */
	LATE_CANCELLATION_SHARE(Stage.LATE_CANCELLATION);

	private final Stage stage;

	PayRuleType(Stage stage) {
		this.stage = stage;
	}

	/** The step of the evaluation order the type belongs to. */
	public Stage stage() {
		return this.stage;
	}

	/**
	 * The steps of the evaluation, in the order they run (see the package documentation). Where a
	 * step applies one rule, the first matching rule in the pay book's order wins, not the highest
	 * rate or the most specific conditions; overlapping conditional rules are not detected, so a
	 * pay book lists the rule that should win first (preview shows the result).
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 12): first
	 * match, highest rate or most specific: the owner decides the precedence.
	 */
	public enum Stage {

		/** One base rule applies: the first that matches. Without one, nothing is paid. */
		BASE,

		/** At most one holiday multiplier applies, on a public holiday: the first that matches. */
		HOLIDAY,

		/** Every matching allowance applies. */
		ALLOWANCE,

		/** For a late cancellation only: the first matching share replaces every other line. */
		LATE_CANCELLATION

	}

}
