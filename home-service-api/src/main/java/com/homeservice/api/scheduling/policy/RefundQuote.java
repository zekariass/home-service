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
	}

}
