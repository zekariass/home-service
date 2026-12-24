package com.homeservice.api.pricing;

/**
 * The fixed rule types of a price book (Design §5.6: "a small set of rule types ... combined in a
 * defined order", not a formula language). New types are added by engineering when a real need
 * appears.
 * <p>
 * <b>Evaluation order.</b> A price book lists its rules grouped in this enum's order, and they are
 * evaluated in exactly that order, each group in the order the rules are listed:
 * <ol>
 * <li>{@link #BASE}, {@link #PER_UNIT} and {@link #TIERED} add the charges; their sum is the
 * charge subtotal.</li>
 * <li>{@link #MINIMUM} tops the charge subtotal up to the minimum, if it is lower.</li>
 * <li>{@link #SURCHARGE} adds surcharges, each a fixed amount or a percentage of the subtotal
 * after the minimum. Surcharges do not compound.</li>
 * <li>{@link #DISCOUNT} subtracts discounts, each a fixed amount or a percentage of the subtotal
 * after surcharges. Discounts do not compound, and together never take the subtotal below
 * zero.</li>
 * <li>{@link #ROUNDING} rounds that subtotal to the customer-facing increment (Design
 * §10.6).</li>
 * <li>{@link #TAX} adds each tax as a percentage of the rounded subtotal, or, for a price that
 * already includes tax, shows the tax it contains without adding it.</li>
 * </ol>
 * This is the order Design §5.6 lists the types in, except that {@link #TIERED}, a charge like
 * {@link #PER_UNIT}, comes before {@link #MINIMUM}, so the minimum applies to every charge.
 * <p>
 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q1): the design names
 * the rule types but does not settle their order. This order is a placeholder for the owner to
 * confirm, in particular that a discount can take a price below its minimum (the minimum applies
 * before discounts), that surcharges apply after the minimum, and that rounding comes before tax.
 * <p>
 * Every line is rounded explicitly: fixed amounts and unit rates are configured at the
 * currency's precision, percentages are rounded to the currency's minor unit with the price
 * book's line rounding mode, taxes with the tax's own mode, and the total is the exact sum of the
 * lines.
 */
public enum PriceRuleType {

	/** A fixed amount: a base rate, a package or per-visit price, or an add-on charge. */
	BASE,

	/**
	 * A rate per unit of a count dimension (for example per bedroom or per hour), or per selected
	 * code of a multiple-choice dimension (for example per extra).
	 */
	PER_UNIT,

	/** An amount chosen by the tier a count dimension falls in, flat, per unit or graduated. */
	TIERED,

	/** The least the charges may come to. */
	MINIMUM,

	/** An extra charge, for example for same-day work or a public holiday. */
	SURCHARGE,

	/**
	 * A reduction, for example by frequency or length of commitment.
	 * <p>
	 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q2): the design
	 * does not say how surcharges and discounts stack. Placeholder: they do not compound (each
	 * percentage applies to the same subtotal), discounts together stop at zero, and the
	 * percentage bounds (above 0 and at most 100) are technical limits, not business caps.
	 */
	DISCOUNT,

	/**
	 * The customer-facing rounding of the price before tax (Design §10.6).
	 * <p>
	 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q4): no module has
	 * a default rounding mode or increment, and markets have no rounding setting yet. Each price
	 * book therefore must carry exactly one rounding rule with its increment and modes; nothing is
	 * assumed when it is missing.
	 * <p>
	 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q7): rounding comes
	 * after the minimum and the discounts, so with mode {@code DOWN} (or {@code HALF_*} near the
	 * edge) it can take a price below its minimum, for example a UGX 75 050 minimum rounded down
	 * to UGX 75 000, or a small subtotal to zero. Whether rounding may go below the minimum or to
	 * zero is not decided; the engine does what the configured mode says.
	 * <p>
	 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q9): with an
	 * exclusive tax the rounded subtotal is taxed afterwards, so the total the customer pays need
	 * not be on the increment (UGX 85 100 + 18% = UGX 100 418), while Design §10.6 speaks of
	 * rounding the price to the nearest UGX 100. Whether the total, rather than the subtotal
	 * before tax, must be on the increment is not decided.
	 * <p>
	 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q10): one line
	 * rounding mode rounds every percentage surcharge (against the customer) and percentage
	 * discount (for the customer). Whether they need separate modes is not decided.
	 */
	ROUNDING,

	/**
	 * A tax line, for example VAT (Design §5.2), configured per market.
	 * <p>
	 * OPEN-QUESTION (P0.23, https://github.com/zekariass/home-service/pull/33, Q3; Plan §3 decision
	 * D6): tax rates, whether prices are shown inclusive or exclusive of tax, the tax base and its
	 * rounding are not decided. This is the mechanism only: every rate, the inclusive flag and the
	 * rounding mode come from the price book, the base is the rounded subtotal, and no rate is
	 * built in or seeded.
	 */
	TAX

}
