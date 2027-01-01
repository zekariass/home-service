package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.shared.money.Money;

/** Entity-to-view mapping of the promotions module. */
final class PromotionViews {

	private PromotionViews() {
	}

	static PromotionView promotion(PromotionEntity promotion, PromotionCounters.@Nullable Usage usage) {
		String currency = promotion.getCurrency();
		PromotionView.Usage counted = (usage == null) ? new PromotionView.Usage(0, 0, Money.zero(currency))
				: new PromotionView.Usage(usage.held(), usage.applied(), Money.of(usage.discountApplied(), currency));
		return new PromotionView(promotion.id(), promotion.getReference(), promotion.getKind(), promotion.getStatus(),
				currency, PromotionCodec.names(promotion.getNames()), promotion.getCode(), discount(promotion),
				eligibility(promotion), promotion.getUsageLimit(), promotion.getUsageLimitPerCustomer(),
				referral(promotion), promotion.getValidFrom(), promotion.getValidUntil(), counted,
				PromotionCodec.ids(promotion.getMakerIds()), promotion.getSubmittedAt(),
				promotion.getApprovedByStaffId(), promotion.getApprovedAt(), promotion.getVersion(),
				Objects.requireNonNull(promotion.getCreatedAt(), "createdAt"),
				Objects.requireNonNull(promotion.getUpdatedAt(), "updatedAt"));
	}

	static PromotionTerms.@Nullable Discount discount(PromotionEntity promotion) {
		DiscountType type = promotion.getDiscountType();
		if (type == null) {
			return null;
		}
		BigDecimal percent = promotion.getDiscountPercent();
		return new PromotionTerms.Discount(type, (percent == null) ? null : percent.stripTrailingZeros(),
				promotion.getMaximumDiscount(), promotion.getFixedAmount());
	}

	static PromotionTerms.@Nullable Eligibility eligibility(PromotionEntity promotion) {
		Boolean firstBooking = promotion.getEligibilityFirstBooking();
		if (firstBooking == null) {
			return null;
		}
		return new PromotionTerms.Eligibility(firstBooking, PromotionCodec.strings(promotion.getEligibilityServiceCodes()),
				promotion.getMinimumSpend(), PromotionCodec.items(promotion.getEligibilityItems()));
	}

	static PromotionTerms.@Nullable Referral referral(PromotionEntity promotion) {
		Money referrer = promotion.getReferrerReward();
		Money referred = promotion.getReferredReward();
		Integer expiry = promotion.getRewardExpiryDays();
		Integer window = promotion.getClaimWindowDays();
		Integer claims = promotion.getMaxClaimsPerReferrer();
		if (referrer == null || referred == null || expiry == null || window == null || claims == null) {
			return null;
		}
		return new PromotionTerms.Referral(referrer, referred, expiry, window, claims);
	}

	static ServiceCreditGrantView grant(ServiceCreditGrantEntity grant) {
		boolean approved = grant.getDecidedByStaffId() != null && grant.getActivatedAt() != null;
		return new ServiceCreditGrantView(grant.id(), grant.getCustomerId(), grant.getSource(), grant.getStatus(),
				grant.getAmount(), grant.getRemaining(), grant.getHeld(), grant.getGoodwillReason(),
				grant.getSourceReference(), grant.getGrantedByStaffId(), approved ? grant.getDecidedByStaffId() : null,
				grant.getActivatedAt(), grant.getExpiresAt(), grant.getRevocationReason(), grant.hasStaffNote(),
				grant.getVersion(), Objects.requireNonNull(grant.getCreatedAt(), "createdAt"));
	}

	static InvoiceDiscountView discount(InvoiceDiscountEntity discount, Map<UUID, PromotionEntity> promotions) {
		return discount(discount, promotions, List.of());
	}

	/** @param grantIds the grants a SERVICE_CREDIT discount reserves */
	static InvoiceDiscountView discount(InvoiceDiscountEntity discount, Map<UUID, PromotionEntity> promotions,
			List<UUID> grantIds) {
		UUID promotionId = discount.getPromotionId();
		PromotionEntity promotion = (promotionId == null) ? null : promotions.get(promotionId);
		List<PromotionName> names = (promotion == null) ? List.of() : PromotionCodec.names(promotion.getNames());
		return new InvoiceDiscountView(discount.id(), discount.getInvoiceId(), discount.getPayerCustomerId(),
				discount.getKind(), discount.getStatus(), promotionId, (promotion == null) ? null : promotion.getCode(),
				names, discount.getAmount(), discount.getCappedBy(), discount.getHeldUntil(), discount.getCreditNoteId(),
				discount.getCreditNoteNumber(), discount.getReleaseReason(), grantIds,
				Objects.requireNonNull(discount.getCreatedAt(), "createdAt"));
	}

}
