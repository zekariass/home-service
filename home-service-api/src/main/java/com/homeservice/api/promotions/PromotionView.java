package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A promotion with its terms, status, usage and who made and approved it (promotions.yaml
 * AdminPromotion). Staff only; never sent to customers.
 *
 * @param code the promotion code, in upper case
 * @param currency the market's currency, which every amount of it is in
 * @param makerIds staff who created, edited or submitted it; none of them may approve it
 * @param version its lockVersion
 */
public record PromotionView(UUID id, String reference, PromotionKind kind, PromotionStatus status, String currency,
		List<PromotionName> names, @Nullable String code, PromotionTerms.@Nullable Discount discount,
		PromotionTerms.@Nullable Eligibility eligibility, @Nullable Integer usageLimit,
		@Nullable Integer usageLimitPerCustomer, PromotionTerms.@Nullable Referral referral, @Nullable Instant validFrom,
		@Nullable Instant validUntil, Usage usage, List<UUID> makerIds, @Nullable Instant submittedAt,
		@Nullable UUID approvedBy, @Nullable Instant approvedAt, long version, Instant createdAt, Instant updatedAt) {

	public PromotionView {
		names = List.copyOf(names);
		makerIds = List.copyOf(makerIds);
	}

	/**
	 * A code's usage: uses held and applied (together what counts against {@code usageLimit}) and
	 * the total discount applied. Zero for a REFERRAL promotion.
	 */
	public record Usage(int held, int applied, Money discountApplied) {

	}

	/** Without the terms. */
	@Override
	public String toString() {
		return "PromotionView[id=" + id + ", kind=" + kind + ", status=" + status + "]";
	}

}
