package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;

/**
 * A promotion's terms, as staff send them (promotions.yaml AdminPromotionInput and
 * AdminPromotionUpdateInput) and as they are stored. A CODE promotion has {@code code},
 * {@code discount}, {@code eligibility}, {@code usageLimit}, {@code usageLimitPerCustomer} and
 * {@code validUntil}; a REFERRAL promotion has {@code referral}. The service checks them against
 * the market (PromotionAdministration).
 *
 * @param names the names in the market's languages
 * @param code the promotion code, as sent (stored in upper case)
 * @param validFrom from when it works; absent: from approval
 * @param validUntil until when it works
 */
public record PromotionTerms(List<PromotionName> names, @Nullable String code, @Nullable Discount discount,
		@Nullable Eligibility eligibility, @Nullable Integer usageLimit, @Nullable Integer usageLimitPerCustomer,
		@Nullable Referral referral, @Nullable Instant validFrom, @Nullable Instant validUntil) {

	public PromotionTerms {
		names = List.copyOf(names);
	}

	/**
	 * A code's discount (Q2): PERCENTAGE with {@code percent} and an optional {@code maximumDiscount},
	 * or FIXED_AMOUNT with {@code amount}.
	 */
	/**
	 * The Money an API amount stands for, as sent: not yet checked against the currency's decimals
	 * or the market's currency, which the service does (422 {@code invalid}, {@code currency_mismatch}).
	 */
	public static Money asSent(MoneyAmount amount) {
		return Money.of(new BigDecimal(amount.amount()), amount.currency());
	}

	/** As {@link #asSent(MoneyAmount)}, for an optional amount. */
	public static @Nullable Money asSentOrNull(@Nullable MoneyAmount amount) {
		return (amount == null) ? null : asSent(amount);
	}

	public record Discount(DiscountType type, @Nullable BigDecimal percent, @Nullable Money maximumDiscount,
			@Nullable Money amount) {

		public Discount {
			Objects.requireNonNull(type, "type");
		}

	}

	/**
	 * Who and what a code applies to (Q4, Q6).
	 *
	 * @param serviceCodes catalogue service codes; empty means every service
	 * @param minimumSpend the eligible base must be at least this before any discount
	 * @param items the invoice items the discount takes from
	 */
	public record Eligibility(boolean firstBookingOnly, List<String> serviceCodes, @Nullable Money minimumSpend,
			List<DiscountableItem> items) {

		public Eligibility {
			serviceCodes = List.copyOf(serviceCodes);
			items = List.copyOf(items);
		}

	}

	/** A referral programme's terms (Q13 to Q16; used by P1.Q1b). */
	public record Referral(Money referrerReward, Money referredReward, int rewardExpiryDays, int claimWindowDays,
			int maxClaimsPerReferrer) {

		public Referral {
			Objects.requireNonNull(referrerReward, "referrerReward");
			Objects.requireNonNull(referredReward, "referredReward");
		}

	}

}
