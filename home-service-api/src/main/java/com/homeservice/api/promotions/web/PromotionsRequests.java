package com.homeservice.api.promotions.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.promotions.DiscountType;
import com.homeservice.api.promotions.DiscountableItem;
import com.homeservice.api.promotions.GoodwillReason;
import com.homeservice.api.promotions.PromotionKind;
import com.homeservice.api.promotions.PromotionName;
import com.homeservice.api.promotions.PromotionTerms;
import com.homeservice.api.promotions.RevocationReason;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * The request bodies of promotions.yaml. Limits are the contract's; rules on the market's data
 * (currency, decimals, languages, catalogue codes) are the services'.
 */
final class PromotionsRequests {

	static final String PROMOTION_CODE = "^[A-Za-z0-9]{4,20}$";

	static final String PERCENT = "^[0-9]{1,3}(\\.[0-9]{1,4})?$";

	static final String CATALOGUE_CODE = "^[a-z][a-z0-9]*(-[a-z0-9]+)*$";

	private PromotionsRequests() {
	}

	/** promotions.yaml PromotionCodeInput. Never logged: a code is a secret until it is used. */
	record PromotionCodeInput(@NotNull @Pattern(regexp = PROMOTION_CODE) String code) {

		@Override
		public String toString() {
			return "PromotionCodeInput[]";
		}

	}

	/** catalogue.yaml CatalogueName. */
	record NameInput(@NotNull String language, @NotNull String name) {

		PromotionName toName() {
			return new PromotionName(this.language, this.name);
		}

	}

	/** promotions.yaml PromotionDiscount. */
	record DiscountInput(@NotNull DiscountType type, @Nullable @Pattern(regexp = PERCENT) String percent,
			@Nullable MoneyAmount maximumDiscount, @Nullable MoneyAmount amount) {

		PromotionTerms.Discount toDiscount() {
			return new PromotionTerms.Discount(this.type, (this.percent == null) ? null : new BigDecimal(this.percent),
					PromotionTerms.asSentOrNull(this.maximumDiscount), PromotionTerms.asSentOrNull(this.amount));
		}

	}

	/** promotions.yaml PromotionEligibility. */
	record EligibilityInput(@NotNull Boolean firstBookingOnly,
			@NotNull @Size(max = 100) List<@NotNull @Pattern(regexp = CATALOGUE_CODE) String> serviceCodes,
			@Nullable MoneyAmount minimumSpend, @NotNull List<@NotNull DiscountableItem> items) {

		PromotionTerms.Eligibility toEligibility() {
			return new PromotionTerms.Eligibility(this.firstBookingOnly, this.serviceCodes, PromotionTerms.asSentOrNull(this.minimumSpend),
					this.items);
		}

	}

	/** promotions.yaml ReferralTerms. */
	record ReferralInput(@NotNull MoneyAmount referrerReward, @NotNull MoneyAmount referredReward,
			@NotNull @Min(1) @Max(3650) Integer rewardExpiryDays, @NotNull @Min(1) @Max(3650) Integer claimWindowDays,
			@NotNull @Min(1) @Max(10000) Integer maxClaimsPerReferrer) {

		PromotionTerms.Referral toReferral() {
			return new PromotionTerms.Referral(PromotionTerms.asSent(this.referrerReward), PromotionTerms.asSent(this.referredReward),
					this.rewardExpiryDays, this.claimWindowDays, this.maxClaimsPerReferrer);
		}

	}

	/** promotions.yaml AdminPromotionInput. */
	record AdminPromotionInput(@NotNull PromotionKind kind, @NotNull List<@Valid @NotNull NameInput> names,
			@Nullable @Pattern(regexp = PROMOTION_CODE) String code, @Nullable @Valid DiscountInput discount,
			@Nullable @Valid EligibilityInput eligibility, @Nullable @Min(1) Integer usageLimit,
			@Nullable @Min(1) Integer usageLimitPerCustomer, @Nullable @Valid ReferralInput referral,
			@Nullable Instant validFrom, @Nullable Instant validUntil) {

		PromotionTerms toTerms() {
			return terms(this.names, this.code, this.discount, this.eligibility, this.usageLimit,
					this.usageLimitPerCustomer, this.referral, this.validFrom, this.validUntil);
		}

		/** Without the terms: the code is a secret until the promotion is active. */
		@Override
		public String toString() {
			return "AdminPromotionInput[kind=" + this.kind + "]";
		}

	}

	/** promotions.yaml AdminPromotionUpdateInput. */
	record AdminPromotionUpdateInput(@NotNull @Min(0) Long lockVersion,
			@NotNull List<@Valid @NotNull NameInput> names,
			@Nullable @Pattern(regexp = PROMOTION_CODE) String code, @Nullable @Valid DiscountInput discount,
			@Nullable @Valid EligibilityInput eligibility, @Nullable @Min(1) Integer usageLimit,
			@Nullable @Min(1) Integer usageLimitPerCustomer, @Nullable @Valid ReferralInput referral,
			@Nullable Instant validFrom, @Nullable Instant validUntil) {

		PromotionTerms toTerms() {
			return terms(this.names, this.code, this.discount, this.eligibility, this.usageLimit,
					this.usageLimitPerCustomer, this.referral, this.validFrom, this.validUntil);
		}

		@Override
		public String toString() {
			return "AdminPromotionUpdateInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** promotions.yaml AdminPromotionTransitionInput. The note stays on the record, never in a log. */
	record AdminPromotionTransitionInput(@NotNull @Min(0) Long lockVersion,
			@Nullable @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "AdminPromotionTransitionInput[lockVersion=" + this.lockVersion + "]";
		}

	}

	/** promotions.yaml ServiceCreditUseInput: the most the customer wants to use, if they say. */
	record ServiceCreditUseInput(@Nullable MoneyAmount maximumAmount) {

		@Override
		public String toString() {
			return "ServiceCreditUseInput[]";
		}

	}

	/** promotions.yaml AdminServiceCreditGrantInput. The note stays on the grant, never in a log. */
	record AdminServiceCreditGrantInput(@NotNull MoneyAmount amount, @NotNull GoodwillReason reason,
			@Nullable @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "AdminServiceCreditGrantInput[reason=" + this.reason + "]";
		}

	}

	/** promotions.yaml AdminServiceCreditRevocationInput. The note stays on the grant, never in a log. */
	record AdminServiceCreditRevocationInput(@NotNull @Min(0) Long lockVersion, @NotNull RevocationReason reason,
			@Nullable @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "AdminServiceCreditRevocationInput[lockVersion=" + this.lockVersion + ", reason=" + this.reason + "]";
		}

	}

	enum Decision {

		APPROVE, REJECT

	}

	/** promotions.yaml AdminDecisionInput. */
	record AdminDecisionInput(@NotNull @Min(0) Long lockVersion, @NotNull Decision decision,
			@Nullable @Size(min = 1, max = 500) String note) {

		@Override
		public String toString() {
			return "AdminDecisionInput[lockVersion=" + this.lockVersion + ", decision=" + this.decision + "]";
		}

	}

	private static PromotionTerms terms(List<NameInput> names, @Nullable String code, @Nullable DiscountInput discount,
			@Nullable EligibilityInput eligibility, @Nullable Integer usageLimit, @Nullable Integer usageLimitPerCustomer,
			@Nullable ReferralInput referral, @Nullable Instant validFrom, @Nullable Instant validUntil) {
		return new PromotionTerms(names.stream().map(NameInput::toName).toList(), code,
				(discount == null) ? null : discount.toDiscount(), (eligibility == null) ? null : eligibility.toEligibility(),
				usageLimit, usageLimitPerCustomer, (referral == null) ? null : referral.toReferral(), validFrom, validUntil);
	}

}
