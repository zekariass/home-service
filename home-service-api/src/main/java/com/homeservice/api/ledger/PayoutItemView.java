package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A payout item (ledger.yaml AdminPayoutItem; a provider's MyPayout shows part of it). Its
 * destination is the payout method it was created with, masked: never the account number.
 *
 * @param amount {@code earnings + tips}; no fee is taken (P1.F2-C Q4)
 * @param earnings the net of the earnings it pays
 * @param tips the tips it pays
 * @param earningIds the earnings it pays
 * @param tipShareIds the tip shares it pays
 * @param accountName the account holder's name, from the destination (personal data)
 * @param channelReference the bank's or the adapter's reference, once known
 */
public record PayoutItemView(UUID id, String reference, UUID batchId, UUID providerId, PayoutItemStatus status,
		Money amount, Money earnings, Money tips, List<UUID> earningIds, List<UUID> tipShareIds, UUID payoutMethodId,
		String channelCode, @Nullable String institutionCode, String accountName, String accountNumberEnding,
		@Nullable String channelReference, Instant createdAt, @Nullable Instant sentAt, @Nullable Instant paidAt,
		@Nullable Instant failedAt, @Nullable PayoutFailureCode failureCode, Instant statusChangedAt) {

	public PayoutItemView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(batchId, "batchId");
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(amount, "amount");
		Objects.requireNonNull(earnings, "earnings");
		Objects.requireNonNull(tips, "tips");
		earningIds = List.copyOf(earningIds);
		tipShareIds = List.copyOf(tipShareIds);
		Objects.requireNonNull(payoutMethodId, "payoutMethodId");
		Objects.requireNonNull(channelCode, "channelCode");
		Objects.requireNonNull(accountName, "accountName");
		Objects.requireNonNull(accountNumberEnding, "accountNumberEnding");
		Objects.requireNonNull(createdAt, "createdAt");
		Objects.requireNonNull(statusChangedAt, "statusChangedAt");
	}

	/** For logs: IDs and codes only, never amounts, the account holder's name or the number's ending. */
	@Override
	public String toString() {
		return "PayoutItemView[id=" + this.id + ", reference=" + this.reference + ", status=" + this.status + "]";
	}

}
