package com.homeservice.api.ledger.payrules;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * What one occurrence of an assignment pays the provider, and how: the lines, their total and the
 * pay-book version used. Recording it as an earning is the ledger's job (P1.F1): the result
 * carries what the earning needs, the gross pay ({@link #total()}), the idempotency key
 * ({@link #sourceKey()}) and the pay-rule version ({@link #payRuleVersion()}). A
 * {@link #preview() preview} has neither, so it cannot be recorded by mistake.
 *
 * @param assignmentId the assignment paid
 * @param occurrenceId the occurrence (visit or shift) paid
 * @param payBook the pay-book version used, with its content hash
 * @param outcome how the assignment ended
 * @param workDate the local date of the work's start in the service location's zone: the date
 * whose holiday status was looked up
 * @param holiday whether {@code workDate} was a public holiday of the market when the pay was
 * evaluated. It comes from the market's live calendar, not from the pay-book version, so a
 * caller that must keep the pay it showed (an offer) stores it with the result (see
 * {@link PayRuleService}).
 * @param lines the pay lines, in evaluation order (see the package documentation)
 * @param total the sum of the lines, at the currency's precision.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/28, open question 14): it can be
 * zero (a rate or amount of 0, a commission of 100 %, paid time rounded down to nothing). Whether
 * a pay book may produce zero pay, or a zero total should be refused or alerted, is not decided;
 * the ledger refuses a zero earning, so P1.F1 must decide what to do with one.
 * @param preview whether this was a preview of a version that may not be published (Admin's pay
 * preview); a preview is never recorded as an earning
 */
public record PayResult(UUID assignmentId, UUID occurrenceId, PayBookVersion payBook, PayOutcome outcome,
		LocalDate workDate, boolean holiday, List<PayLine> lines, Money total, boolean preview) {

	public PayResult {
		Objects.requireNonNull(assignmentId, "assignmentId");
		Objects.requireNonNull(occurrenceId, "occurrenceId");
		Objects.requireNonNull(payBook, "payBook");
		Objects.requireNonNull(outcome, "outcome");
		Objects.requireNonNull(workDate, "workDate");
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
	 * The earning's idempotency key, {@code assignment:<assignment id>:occurrence:<occurrence
	 * id>:pay}: one earning per occurrence of an assignment, recorded once however often the work
	 * is evaluated, and a distinct earning for every shift of a placement. It holds no personal
	 * data.
	 * @throws IllegalStateException for a {@link #preview() preview}, which is never an earning
	 */
	public String sourceKey() {
		requireNotPreview();
		return "assignment:" + this.assignmentId + ":occurrence:" + this.occurrenceId + ":pay";
	}

	/**
	 * The pay-rule version the earning records (Design §10.8), for example
	 * {@code ledger.pay-book/standard/3}: the {@link PayBookVersion#ref() ref} in text form.
	 * @throws IllegalStateException for a {@link #preview() preview}, which is never an earning
	 */
	public String payRuleVersion() {
		requireNotPreview();
		return this.payBook.ref().toString();
	}

	private void requireNotPreview() {
		if (this.preview) {
			throw new IllegalStateException("A pay preview is never recorded as an earning: it has no earning key or "
					+ "pay-rule version");
		}
	}

	/** For logs: the IDs, version and outcome, never the amounts (personal financial data). */
	@Override
	public String toString() {
		return "PayResult[assignmentId=" + this.assignmentId + ", occurrenceId=" + this.occurrenceId + ", payBook="
				+ this.payBook.ref() + ", outcome=" + this.outcome + ", preview=" + this.preview + "]";
	}

}
