/**
 * The pay book (Design §10.8, §7.5): provider pay rules as versioned configuration, and the
 * evaluation that turns one assignment's facts into the provider's pay. Published to every module
 * as the {@code payrules} named interface of the ledger module.
 * <p>
 * <b>Why here.</b> The ledger module owns provider earnings and commissions (Design §15.2: "Ledger
 * and payouts: double-entry ledger, earnings states, commissions, ..."), and an earning is the
 * only thing a pay evaluation produces. The pricing module owns the price book; keeping the pay
 * book in a different module from it is what Design §10.8 asks for ("provider pay has its own
 * rules, separate from customer pricing"), and the module boundary test then stops pay code from
 * reading pricing internals.
 * <p>
 * <b>Price book and pay book are separate.</b> Nothing here reads a customer price, a discount, a
 * promotion, a service credit or customer-facing rounding. The facts of an evaluation
 * ({@link com.homeservice.api.ledger.payrules.PayFacts}) describe the work: the job type, the
 * provider's skill and certification level, the worked or scheduled period with the service
 * location's time zone, and the outcome. The one exception is the commission percentage rule
 * type, which needs an amount to take the commission from; it is a separate, explicitly named
 * fact, {@link com.homeservice.api.ledger.payrules.PayFacts#commissionableAmount()}, read by no
 * other rule type. {@code PayRulesDependencyTests} fails the build if this package comes to
 * depend on the pricing, promotions, billing, booking or customer modules.
 * <p>
 * <b>Configuration.</b> One P0.20 config type, {@code ledger.pay-book}, registered by this
 * package. A pay book is configured per market and per key (for example {@code standard}),
 * versioned by {@link com.homeservice.api.administration.versioning.ConfigVersions}, and every
 * version needs maker-checker approval before it is published, because a pay book decides what
 * providers are paid. Design §9.2 lists pricing changes and payout batches as maker-checker
 * actions but does not name pay rules; requiring approval for them too is a technical safety
 * default by analogy, which the owner can relax. A pay book must pay in its market's currency.
 * In a market that is not active that currency cannot be confirmed, so nothing is saved or
 * evaluated there (fail closed).
 * The content format is documented on {@link com.homeservice.api.ledger.payrules.PayRuleType}.
 * <p>
 * <b>Evaluation order</b>, the same for every pay book:
 * <ol>
 * <li><b>Base pay</b>: the first rule in the pay book's order of type {@code HOURLY_RATE},
 * {@code SHIFT_RATE}, {@code PER_JOB} or {@code COMMISSION_PERCENTAGE} whose conditions match:
 * the first match wins, not the highest rate ({@link
 * com.homeservice.api.ledger.payrules.PayRuleType.Stage}). If none matches, the evaluation fails
 * ({@link com.homeservice.api.ledger.payrules.NoApplicablePayRuleException}) rather than paying
 * nothing silently.</li>
 * <li><b>Holiday premium</b>: if the work starts on a public holiday of the market (local date of
 * the start in the service location's zone), the first matching {@code HOLIDAY_MULTIPLIER} adds
 * the base pay times (multiplier - 1).</li>
 * <li><b>Allowances</b>: every matching {@code ALLOWANCE}, in the pay book's order.</li>
 * <li><b>Late-cancellation share</b>: only for {@link com.homeservice.api.ledger.payrules.PayOutcome#LATE_CANCELLED}.
 * Steps 1 to 3 are worked out for the scheduled period, and the first matching
 * {@code LATE_CANCELLATION_SHARE} pays its percentage of them; it is then the only line.</li>
 * </ol>
 * Each computed line (hourly pay, commission, holiday premium, late-cancellation share) is
 * rounded once, with the pay book's own rounding rule. Fixed lines (shift rate, per job,
 * allowance) are paid as configured, and the validator refuses a fixed amount that is not a
 * multiple of the rounding increment, so every line is a multiple of it. The total is the sum of
 * the lines, so the lines always add up to the total.
 * <p>
 * <b>Versions.</b> New work (a job offer that shows pay up front, Design §7.5) takes the version
 * in force with {@link com.homeservice.api.ledger.payrules.PayRuleService#activeAt} and stores its
 * version. Every later evaluation of that work names the stored version, so publishing a new pay
 * book never changes which rules earlier work is paid by, and every
 * {@link com.homeservice.api.ledger.payrules.PayResult} carries the version and content hash it
 * used, for the earning to record. Whether the work is on a public holiday is looked up in the
 * market's calendar at each evaluation, not fixed by the version (see
 * {@link com.homeservice.api.ledger.payrules.PayRuleService}).
 * <p>
 * <b>No values in code.</b> Nothing in this package holds a rate, an amount, a multiplier, a
 * share, a rounding rule or a paid-time step. They are configuration, and until decision D1 (the
 * provider employment model, Plan §3) is made they are illustrative: the tests use values
 * labelled illustrative, and a market has no pay book until one is published.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one.
 */
@NamedInterface("payrules")
@NullMarked
package com.homeservice.api.ledger.payrules;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
