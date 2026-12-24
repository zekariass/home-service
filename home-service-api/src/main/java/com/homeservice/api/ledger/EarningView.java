package com.homeservice.api.ledger;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A provider's earning: what they earned for one piece of work and where it is in its lifecycle.
 *
 * @param id the earning's ID (UUIDv7)
 * @param sourceKey the business event it was recorded for
 * @param providerId the provider
 * @param reference the record it is for
 * @param payRuleVersion the pay-rule version it was calculated with, if known
 * @param status its state
 * @param gross the gross pay
 * @param withheld the tax withheld from it
 * @param net what the provider is owed: gross minus withheld
 * @param workCompletedAt when the work was completed
 * @param availableAt when its hold ends
 * @param version its optimistic-lock version, raised by every status change
 * @param createdAt when it was recorded
 * @param updatedAt when its status last changed
 */
public record EarningView(UUID id, String sourceKey, UUID providerId, LedgerReference reference,
		@Nullable String payRuleVersion, EarningStatus status, Money gross, Money withheld, Money net,
		Instant workCompletedAt, Instant availableAt, long version, Instant createdAt, Instant updatedAt) {

	public EarningView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(sourceKey, "sourceKey");
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(gross, "gross");
		Objects.requireNonNull(withheld, "withheld");
		Objects.requireNonNull(net, "net");
		Objects.requireNonNull(workCompletedAt, "workCompletedAt");
		Objects.requireNonNull(availableAt, "availableAt");
		Objects.requireNonNull(createdAt, "createdAt");
		Objects.requireNonNull(updatedAt, "updatedAt");
	}

	/**
	 * For logs and messages: its ID, reference, status, currency and version, never the provider's ID or amounts (personal financial
	 * data must not reach logs).
	 */
	@Override
	public String toString() {
		return "EarningView[id=" + this.id + ", reference=" + this.reference + ", status=" + this.status + ", currency="
				+ currency() + ", version=" + this.version + "]";
	}

	/** The currency of its amounts. */
	public String currency() {
		return this.gross.currency();
	}

	/**
	 * Whether it was recorded from exactly this request, so a repeated request can return it. The
	 * database keeps microseconds, so the completion time is compared at that precision.
	 */
	boolean matches(NewEarning earning) {
		return this.providerId.equals(earning.providerId()) && this.reference.equals(earning.reference())
				&& Objects.equals(this.payRuleVersion, earning.payRuleVersion()) && this.gross.equals(earning.gross())
				&& this.workCompletedAt.equals(earning.workCompletedAt().truncatedTo(ChronoUnit.MICROS));
	}

}
