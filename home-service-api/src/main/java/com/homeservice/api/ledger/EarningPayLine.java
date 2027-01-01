package com.homeservice.api.ledger;

import java.time.Duration;
import java.util.Objects;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.ledger.payrules.PayLine;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.shared.money.Money;

/**
 * One pay line of an earning, as the pay rules calculated it (Design §7.5: a pay statement "lists
 * every job, allowance, tip and deduction"). Only what a provider may see: the rule, its type, the
 * paid time and the amount, never a basis or a percentage (a provider never sees the customer's
 * price).
 *
 * @param ruleId the pay-book rule's ID
 * @param type the rule's type
 * @param amount the line's amount, at the currency's precision
 * @param paidMinutes for {@link PayRuleType#HOURLY_RATE}, the paid time after the pay book's rounding
 */
public record EarningPayLine(String ruleId, PayRuleType type, Money amount, @Nullable Integer paidMinutes) {

	private static final Pattern RULE_ID = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	public EarningPayLine {
		Objects.requireNonNull(ruleId, "ruleId");
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(amount, "amount");
		if (ruleId.length() > 64 || !RULE_ID.matcher(ruleId).matches()) {
			throw new IllegalArgumentException("A pay rule ID is lower-case kebab case, at most 64 characters: " + ruleId);
		}
		if (paidMinutes != null && paidMinutes < 0) {
			throw new IllegalArgumentException("Paid minutes must not be negative");
		}
	}

	/** The line of a pay result. */
	public static EarningPayLine of(PayLine line) {
		Duration paidTime = line.paidTime();
		return new EarningPayLine(line.ruleId(), line.type(), line.amount(),
				(paidTime != null) ? Math.toIntExact(paidTime.toMinutes()) : null);
	}

	/** For logs and messages: the rule and the currency, never the amount. */
	@Override
	public String toString() {
		return "EarningPayLine[ruleId=" + this.ruleId + ", type=" + this.type + ", currency=" + this.amount.currency() + "]";
	}

}
