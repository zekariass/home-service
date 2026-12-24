package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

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
 */
public record NewEarning(String sourceKey, UUID providerId, LedgerReference reference, @Nullable String payRuleVersion,
		Money gross, Instant workCompletedAt) {

	public NewEarning {
		Objects.requireNonNull(sourceKey, "sourceKey");
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(gross, "gross");
		Objects.requireNonNull(workCompletedAt, "workCompletedAt");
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
