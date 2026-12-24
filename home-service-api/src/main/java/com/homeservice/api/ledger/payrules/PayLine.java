package com.homeservice.api.ledger.payrules;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One line of an assignment's pay, as a pay statement shows it (Design §7.5: "a pay statement ...
 * that lists every job, allowance, tip and deduction").
 *
 * @param ruleId the pay-book rule that produced it
 * @param type that rule's type
 * @param amount the line's amount, rounded with the pay book's rule, at the currency's precision
 * @param rate for {@link PayRuleType#HOURLY_RATE}, the rate per hour exactly as configured: it is
 * a rate, not an amount, so it may have up to 4 decimal places and is not aligned to the
 * currency (show it with its own scale, never through {@code requireAligned} or
 * {@code MoneyAmount}); for {@link PayRuleType#SHIFT_RATE}, {@link PayRuleType#PER_JOB} and
 * {@link PayRuleType#ALLOWANCE}, the configured amount at the currency's precision; otherwise
 * {@code null}
 * @param paidTime for {@link PayRuleType#HOURLY_RATE}, the paid time after the pay book's
 * {@code paidTime} rounding; otherwise {@code null}
 * @param basis the amount a factor was applied to: the commissionable amount, the base pay for a
 * holiday premium, or the pay the job would have earned for a late-cancellation share; otherwise
 * {@code null}
 * @param factor the configured percentage (commission, late-cancellation share) or multiplier
 * (holiday); otherwise {@code null}
 */
public record PayLine(String ruleId, PayRuleType type, Money amount, @Nullable Money rate,
		@Nullable Duration paidTime, @Nullable Money basis, @Nullable BigDecimal factor) {

	public PayLine {
		Objects.requireNonNull(ruleId, "ruleId");
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(amount, "amount");
	}

	/** For logs and messages: the rule and the currency, never amounts (personal financial data). */
	@Override
	public String toString() {
		return "PayLine[ruleId=" + this.ruleId + ", type=" + this.type + ", currency=" + this.amount.currency() + "]";
	}

}
