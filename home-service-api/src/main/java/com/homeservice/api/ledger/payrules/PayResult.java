package com.homeservice.api.ledger.payrules;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * What one assignment pays the provider, and how: the lines, their total and the pay-book version
 * used. Recording it as an earning is the ledger's job (P1.F1): the result carries what the
 * earning needs, the gross pay ({@link #total()}), the idempotency key ({@link #sourceKey()}) and
 * the pay-rule version ({@link #payRuleVersion()}).
 *
 * @param assignmentId the assignment paid
 * @param payBook the pay-book version used, with its content hash
 * @param outcome how the assignment ended
 * @param holiday whether the work started on a public holiday of the market
 * @param lines the pay lines, in evaluation order (see the package documentation)
 * @param total the sum of the lines, at the currency's precision; zero only if the configured
 * amounts make it so
 * @param preview whether this was a preview of a version that may not be published (Admin's pay
 * preview); a preview is never recorded as an earning
 */
public record PayResult(UUID assignmentId, PayBookVersion payBook, PayOutcome outcome, boolean holiday,
		List<PayLine> lines, Money total, boolean preview) {

	public PayResult {
		Objects.requireNonNull(assignmentId, "assignmentId");
		Objects.requireNonNull(payBook, "payBook");
		Objects.requireNonNull(outcome, "outcome");
		lines = List.copyOf(lines);
		Objects.requireNonNull(total, "total");
		Money sum = Money.zero(total.currency());
		for (PayLine line : lines) {
			sum = sum.plus(line.amount());
		}
		if (!sum.equals(total)) {
			throw new IllegalArgumentException("The pay lines must add up to the total");
		}
	}

	/**
	 * The earning's idempotency key, {@code assignment:<assignment id>:pay}: one earning per
	 * assignment, recorded once however often the work is evaluated. It holds no personal data.
	 */
	public String sourceKey() {
		return "assignment:" + this.assignmentId + ":pay";
	}

	/**
	 * The pay-rule version the earning records (Design §10.8), for example
	 * {@code ledger.pay-book/standard/3}: the {@link PayBookVersion#ref() ref} in text form.
	 */
	public String payRuleVersion() {
		return this.payBook.ref().toString();
	}

	/** For logs: the source key and version, never the amounts (personal financial data). */
	@Override
	public String toString() {
		return "PayResult[sourceKey=" + sourceKey() + ", payBook=" + payRuleVersion() + ", outcome=" + this.outcome
				+ ", preview=" + this.preview + "]";
	}

}
