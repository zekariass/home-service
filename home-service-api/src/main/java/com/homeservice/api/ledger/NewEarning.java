package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.shared.money.Money;

/**
 * A provider earning to record, as calculated by the pay rules (P0.24) for completed work.
 *
 * @param sourceKey the business event, for idempotency, for example
 * {@code assignment:<assignment id>:pay}: recording the same key twice returns the first earning.
 * It appears in logs and error messages, so it never contains personal data such as a provider's
 * ID or name
 * @param providerId the provider who earned it
 * @param reference the record it is for: an order, visit, placement or payment
 * @param payRuleVersion the version of the pay rule it was calculated with, if known
 * @param gross the gross pay, before withholding, rounded to the currency's precision by the caller
 * @param workCompletedAt when the work was completed; the earning's hold starts here
 * @param occurrenceId the visit (occurrence) it is for, if it is for one
 * @param assignmentId the provider's assignment to that visit, if known
 * @param payLines the pay rules' lines, which add up to {@code gross}; empty when not known
 */
public record NewEarning(String sourceKey, UUID providerId, LedgerReference reference, @Nullable String payRuleVersion,
		Money gross, Instant workCompletedAt, @Nullable UUID occurrenceId, @Nullable UUID assignmentId,
		List<EarningPayLine> payLines) {

	public NewEarning {
		Objects.requireNonNull(sourceKey, "sourceKey");
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(gross, "gross");
		Objects.requireNonNull(workCompletedAt, "workCompletedAt");
		payLines = List.copyOf(payLines);
		if (sourceKey.isBlank() || sourceKey.length() > Posting.MAX_SOURCE_KEY_LENGTH) {
			throw new IllegalArgumentException(
					"Source key must be 1 to " + Posting.MAX_SOURCE_KEY_LENGTH + " characters: '" + sourceKey + "'");
		}
		if (!gross.isPositive()) {
			throw new IllegalArgumentException("An earning's gross pay must be positive: " + sourceKey);
		}
		if (payRuleVersion != null && payRuleVersion.isBlank()) {
			throw new IllegalArgumentException("payRuleVersion must not be blank");
		}
		if (!payLines.isEmpty()) {
			Money sum = Money.zero(gross.currency());
			for (EarningPayLine line : payLines) {
				sum = sum.plus(line.amount());
			}
			if (!sum.equals(gross)) {
				throw new IllegalArgumentException("An earning's pay lines must add up to its gross pay: " + sourceKey);
			}
		}
	}

	/** An earning without a visit, an assignment or pay lines. */
	public NewEarning(String sourceKey, UUID providerId, LedgerReference reference, @Nullable String payRuleVersion,
			Money gross, Instant workCompletedAt) {
		this(sourceKey, providerId, reference, payRuleVersion, gross, workCompletedAt, null, null, List.of());
	}

	/**
	 * The earning of an evaluated pay result: its source key, pay-rule version, total as the gross
	 * pay, lines, occurrence and assignment.
	 * @throws IllegalStateException for a preview, which is never an earning
	 * @throws IllegalArgumentException if the total is not positive
	 */
	public static NewEarning of(PayResult pay, UUID providerId, LedgerReference reference, Instant workCompletedAt) {
		return new NewEarning(pay.sourceKey(), providerId, reference, pay.payRuleVersion(), pay.total(),
				workCompletedAt, pay.occurrenceId(), pay.assignmentId(),
				pay.lines().stream().map(EarningPayLine::of).toList());
	}

	/**
	 * For logs and messages: the source key, reference and currency, never the provider's ID or
	 * amounts (personal financial data must not reach logs).
	 */
	@Override
	public String toString() {
		return "NewEarning[sourceKey=" + this.sourceKey + ", reference=" + this.reference + ", currency="
				+ this.gross.currency() + "]";
	}

}
