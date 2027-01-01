package com.homeservice.api.ledger;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.shared.money.Money;

/**
 * A payout batch with its totals (ledger.yaml AdminPayoutBatch). {@code total} is the sum of its
 * items' amounts, {@code paid} of the PAID ones, {@code failed} of the FAILED and CANCELLED ones.
 *
 * @param version its {@code lockVersion}, raised with every change to the batch or one of its items
 */
public record PayoutBatchView(UUID id, String reference, PayoutBatchStatus status, String channelCode,
		PayoutsSettings.Kind channelKind, LocalDate periodEnd, String currency, int itemCount, Money total,
		int paidItemCount, Money paid, int failedItemCount, Money failed, UUID createdBy, Instant createdAt,
		@Nullable UUID decidedBy, @Nullable Instant decidedAt, @Nullable String decisionNote,
		@Nullable UUID cancelledBy, @Nullable Instant cancelledAt, @Nullable String cancellationNote,
		@Nullable UUID exportedBy, @Nullable Instant exportedAt, @Nullable UUID resultsUploadedBy,
		@Nullable Instant resultsUploadedAt, @Nullable Instant startedAt, @Nullable Instant completedAt, long version,
		Instant statusChangedAt) {

	public PayoutBatchView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(reference, "reference");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(channelCode, "channelCode");
		Objects.requireNonNull(channelKind, "channelKind");
		Objects.requireNonNull(periodEnd, "periodEnd");
		Objects.requireNonNull(currency, "currency");
		Objects.requireNonNull(total, "total");
		Objects.requireNonNull(paid, "paid");
		Objects.requireNonNull(failed, "failed");
		Objects.requireNonNull(createdBy, "createdBy");
		Objects.requireNonNull(createdAt, "createdAt");
		Objects.requireNonNull(statusChangedAt, "statusChangedAt");
	}

	/** For logs: IDs and codes only, never amounts or notes. */
	@Override
	public String toString() {
		return "PayoutBatchView[id=" + this.id + ", reference=" + this.reference + ", status=" + this.status
				+ ", channelCode=" + this.channelCode + "]";
	}

}
