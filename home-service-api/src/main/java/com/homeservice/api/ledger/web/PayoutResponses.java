package com.homeservice.api.ledger.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.ledger.PayoutBatchStatus;
import com.homeservice.api.ledger.PayoutBatchView;
import com.homeservice.api.ledger.PayoutChannelView;
import com.homeservice.api.ledger.PayoutFailureCode;
import com.homeservice.api.ledger.PayoutInstitution;
import com.homeservice.api.ledger.PayoutItemStatus;
import com.homeservice.api.ledger.PayoutItemView;
import com.homeservice.api.ledger.PayoutMethodStatus;
import com.homeservice.api.ledger.PayoutMethodView;
import com.homeservice.api.ledger.PayoutPage;
import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The payout response bodies of ledger.yaml (PAYOUTS), mapped by hand from the views. Account
 * numbers appear only as their last four characters ({@code accountNumberEnding}).
 */
final class PayoutResponses {

	private PayoutResponses() {
	}

	private static MoneyAmount money(Money money, CurrencyDefinitions currencies) {
		return MoneyAmount.of(money, currencies.require(money.currency()));
	}

	/** catalogue.yaml CatalogueName. */
	record CatalogueNameResponse(String language, String name) {

	}

	/** ledger.yaml PayoutChannel. */
	record PayoutChannelResponse(String code, PayoutsSettings.Kind kind, List<CatalogueNameResponse> names,
			boolean institutionRequired, List<PayoutInstitution> institutions) {

		static PayoutChannelResponse from(PayoutChannelView channel) {
			return new PayoutChannelResponse(channel.code(), channel.kind(),
					channel.names().stream().map(name -> new CatalogueNameResponse(name.language(), name.text())).toList(),
					channel.institutionRequired(), channel.institutions());
		}

	}

	/** ledger.yaml PayoutChannelList. */
	record PayoutChannelListResponse(List<PayoutChannelResponse> items) {

		static PayoutChannelListResponse from(List<PayoutChannelView> channels) {
			return new PayoutChannelListResponse(channels.stream().map(PayoutChannelResponse::from).toList());
		}

	}

	/** ledger.yaml PayoutMethod. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayoutMethodResponse(UUID id, UUID providerId, PayoutMethodStatus status, String channelCode,
			PayoutsSettings.Kind channelKind, @Nullable String institutionCode, String accountName,
			String accountNumberEnding, Instant createdAt, Instant usableFrom, @Nullable Instant replacedAt) {

		static PayoutMethodResponse from(PayoutMethodView method) {
			return new PayoutMethodResponse(method.id(), method.providerId(), method.status(), method.channelCode(),
					method.channelKind(), method.institutionCode(), method.accountName(), method.accountNumberEnding(),
					method.createdAt(), method.usableFrom(), method.replacedAt());
		}

		/** Never the account holder's name. */
		@Override
		public String toString() {
			return "PayoutMethodResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** ledger.yaml PayoutMethodList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayoutMethodListResponse(List<PayoutMethodResponse> items, @Nullable String nextCursor) {

		static PayoutMethodListResponse from(PayoutPage<PayoutMethodView> page) {
			return new PayoutMethodListResponse(page.items().stream().map(PayoutMethodResponse::from).toList(),
					page.nextCursor());
		}

	}

	/** ledger.yaml PayoutDestination. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PayoutDestinationResponse(UUID payoutMethodId, String channelCode, @Nullable String institutionCode,
			String accountNumberEnding) {

		static PayoutDestinationResponse from(PayoutItemView item) {
			return new PayoutDestinationResponse(item.payoutMethodId(), item.channelCode(), item.institutionCode(),
					item.accountNumberEnding());
		}

	}

	/** ledger.yaml MyPayout. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyPayoutResponse(UUID id, String reference, PayoutItemStatus status, MoneyAmount amount,
			MoneyAmount earnings, MoneyAmount tips, PayoutDestinationResponse destination, Instant createdAt,
			@Nullable Instant sentAt, @Nullable Instant paidAt, @Nullable Instant failedAt,
			@Nullable PayoutFailureCode failureCode, Instant statusChangedAt) {

		static MyPayoutResponse from(PayoutItemView item, CurrencyDefinitions currencies) {
			return new MyPayoutResponse(item.id(), item.reference(), item.status(), money(item.amount(), currencies),
					money(item.earnings(), currencies), money(item.tips(), currencies),
					PayoutDestinationResponse.from(item), item.createdAt(), item.sentAt(), item.paidAt(),
					item.failedAt(), item.failureCode(), item.statusChangedAt());
		}

	}

	/** ledger.yaml MyPayoutList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyPayoutListResponse(List<MyPayoutResponse> items, @Nullable String nextCursor) {

		static MyPayoutListResponse from(PayoutPage<PayoutItemView> page, CurrencyDefinitions currencies) {
			return new MyPayoutListResponse(
					page.items().stream().map(item -> MyPayoutResponse.from(item, currencies)).toList(),
					page.nextCursor());
		}

	}

	/** ledger.yaml AdminPayoutItem. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPayoutItemResponse(UUID id, String reference, UUID batchId, UUID providerId, PayoutItemStatus status,
			MoneyAmount amount, MoneyAmount earnings, MoneyAmount tips, List<UUID> earningIds, List<UUID> tipShareIds,
			PayoutDestinationResponse destination, String accountName, @Nullable String channelReference,
			Instant createdAt, @Nullable Instant sentAt, @Nullable Instant paidAt, @Nullable Instant failedAt,
			@Nullable PayoutFailureCode failureCode, Instant statusChangedAt) {

		static AdminPayoutItemResponse from(PayoutItemView item, CurrencyDefinitions currencies) {
			return new AdminPayoutItemResponse(item.id(), item.reference(), item.batchId(), item.providerId(),
					item.status(), money(item.amount(), currencies), money(item.earnings(), currencies),
					money(item.tips(), currencies), item.earningIds(), item.tipShareIds(),
					PayoutDestinationResponse.from(item), item.accountName(), item.channelReference(), item.createdAt(),
					item.sentAt(), item.paidAt(), item.failedAt(), item.failureCode(), item.statusChangedAt());
		}

		/** Never the account holder's name. */
		@Override
		public String toString() {
			return "AdminPayoutItemResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** ledger.yaml AdminPayoutItemList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPayoutItemListResponse(List<AdminPayoutItemResponse> items, @Nullable String nextCursor) {

		static AdminPayoutItemListResponse from(PayoutPage<PayoutItemView> page, CurrencyDefinitions currencies) {
			return new AdminPayoutItemListResponse(
					page.items().stream().map(item -> AdminPayoutItemResponse.from(item, currencies)).toList(),
					page.nextCursor());
		}

	}

	/**
	 * ledger.yaml AdminPayoutBatch. {@code approvalId} is never given: the batch is not mirrored in
	 * identity's approval queue until identity has the owner-decided flag (ledger.yaml ONE DECISION
	 * CHANNEL, Follow-ups).
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPayoutBatchResponse(UUID id, String reference, PayoutBatchStatus status, String channelCode,
			PayoutsSettings.Kind channelKind, LocalDate periodEnd, String currency, int itemCount, MoneyAmount total,
			int paidItemCount, MoneyAmount paid, int failedItemCount, MoneyAmount failed, UUID createdBy,
			Instant createdAt, @Nullable UUID approvalId, @Nullable UUID decidedBy, @Nullable Instant decidedAt,
			@Nullable String decisionNote,
			@Nullable UUID cancelledBy, @Nullable Instant cancelledAt, @Nullable String cancellationNote,
			@Nullable UUID exportedBy, @Nullable Instant exportedAt, @Nullable UUID resultsUploadedBy,
			@Nullable Instant resultsUploadedAt, @Nullable Instant startedAt, @Nullable Instant completedAt,
			long lockVersion, Instant statusChangedAt) {

		static AdminPayoutBatchResponse from(PayoutBatchView batch, CurrencyDefinitions currencies) {
			return new AdminPayoutBatchResponse(batch.id(), batch.reference(), batch.status(), batch.channelCode(),
					batch.channelKind(), batch.periodEnd(), batch.currency(), batch.itemCount(),
					money(batch.total(), currencies), batch.paidItemCount(), money(batch.paid(), currencies),
					batch.failedItemCount(), money(batch.failed(), currencies), batch.createdBy(), batch.createdAt(),
					null, batch.decidedBy(), batch.decidedAt(), batch.decisionNote(), batch.cancelledBy(),
					batch.cancelledAt(), batch.cancellationNote(), batch.exportedBy(), batch.exportedAt(),
					batch.resultsUploadedBy(), batch.resultsUploadedAt(), batch.startedAt(), batch.completedAt(),
					batch.version(), batch.statusChangedAt());
		}

		/** Never the notes. */
		@Override
		public String toString() {
			return "AdminPayoutBatchResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** ledger.yaml AdminPayoutBatchList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPayoutBatchListResponse(List<AdminPayoutBatchResponse> items, @Nullable String nextCursor) {

		static AdminPayoutBatchListResponse from(PayoutPage<PayoutBatchView> page, CurrencyDefinitions currencies) {
			return new AdminPayoutBatchListResponse(
					page.items().stream().map(batch -> AdminPayoutBatchResponse.from(batch, currencies)).toList(),
					page.nextCursor());
		}

	}

}
