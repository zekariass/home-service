/**
 * Policies (Design §5.1, §10.7, §4.2, §6.6): cancellation, rescheduling, refund, overtime and
 * replacement policies as versioned configuration, and the evaluation API that answers questions
 * such as "what does cancelling this occurrence now cost?". Published to every module as the
 * {@code policy} named interface of the scheduling module.
 * <p>
 * <b>Why here.</b> Policies govern agreements and their occurrences: an agreement "holds the
 * policies in force" (Design §4.3), and the actions they govern (cancelling or rescheduling an
 * occurrence, an extension, a replacement) are this module's change requests (Design §15.2).
 * Billing (refunds) and fulfilment (late cancellations, overtime) call the same API.
 * <p>
 * <b>Configuration.</b> Each {@link com.homeservice.api.scheduling.policy.PolicyKind PolicyKind} is
 * one P0.20 config type, {@code scheduling.<kind>-policy}, registered by this package. A policy is
 * configured per market and per policy key (for example the service variant's code), versioned by
 * {@link com.homeservice.api.administration.versioning.ConfigVersions}, and every version needs
 * maker-checker approval before it is published, because a policy decides what a customer is
 * charged or refunded (Design §9.2). The content format of each kind is documented on its
 * constant. Policies are built from a small fixed set of rule types, in the spirit of Design §5.6:
 * notice tiers and a charge (free, a percentage of the price, a fixed fee or not allowed) for
 * cancellation, rescheduling and replacement; a refund rule per refund case; a step and a
 * maximum for overtime. New rule types are added by engineering.
 * <p>
 * <b>No values in code.</b> Nothing in this package holds a threshold, a percentage or a fee.
 * They are configuration, and until decision D7 (Plan §3) is made they are illustrative: the
 * tests use illustrative values, and a market has no policy until one is published. Evaluating
 * without a policy is not possible, so nothing silently assumes "free".
 * <p>
 * <b>Evaluation.</b> {@link com.homeservice.api.scheduling.policy.PolicyService} reads the
 * version a record refers to ({@link com.homeservice.api.administration.versioning.ConfigVersionRef
 * ConfigVersionRef}), never "the current one", and evaluates it as a pure function of the version,
 * the inputs and the time from the injected {@code Clock}. Every result records the version and
 * content hash it used. Amounts are {@link com.homeservice.api.shared.money.Money}, percentages
 * exact decimals, and rounding is the policy's own explicit rule.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one.
 */
@NamedInterface("policy")
@NullMarked
package com.homeservice.api.scheduling.policy;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.NamedInterface;
