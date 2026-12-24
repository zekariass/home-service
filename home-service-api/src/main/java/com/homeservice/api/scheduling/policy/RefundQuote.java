package com.homeservice.api.scheduling.policy;

import java.time.Instant;
import java.util.Objects;

import com.homeservice.api.shared.money.Money;

/**
 * What a {@link PolicyKind#REFUND} policy refunds in one case.
 *
 * @param policy the version used
 * @param evaluatedAt when it was evaluated (now, from the clock)
 * @param refundCase why money is refunded
 * @param rule the rule that applied
 * @param paid what was paid
 * @param refund what is refunded, at the currency's precision, from zero to {@code paid}
 * @param retained what is kept: {@code paid - refund}
 */
public record RefundQuote(PolicyVersion policy, Instant evaluatedAt, RefundCase refundCase, RefundRuleType rule,
		Money paid, Money refund, Money retained) {

	public RefundQuote {
		Objects.requireNonNull(policy, "policy");
		Objects.requireNonNull(evaluatedAt, "evaluatedAt");
		Objects.requireNonNull(refundCase, "refundCase");
		Objects.requireNonNull(rule, "rule");
		Objects.requireNonNull(paid, "paid");
		Objects.requireNonNull(refund, "refund");
		Objects.requireNonNull(retained, "retained");
		if (!refund.currency().equals(paid.currency()) || !retained.currency().equals(paid.currency())) {
			throw new IllegalArgumentException("Paid, refund and retained must be in one currency");
		}
		// The money invariant every caller relies on: a refund is never negative and never more
		// than was paid, and nothing is lost or created between the refund and the rest.
		if (refund.isNegative() || refund.isGreaterThan(paid)) {
			throw new IllegalArgumentException("A refund must be from zero to what was paid: " + refund + " of " + paid);
		}
		if (!retained.equals(paid.minus(refund))) {
			throw new IllegalArgumentException("Retained must be paid minus refund: " + retained);
		}
	}

}
