package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;

/**
 * Promotions settings ({@code home-service.promotions}). Promotion terms are on the promotion
 * records, which staff configure; what is left is market configuration (promotions.yaml
 * CONFIGURATION), keyed by market code, every value ILLUSTRATIVE until D13. A market without an
 * entry takes no promotion codes: every code is {@code code_not_found} there, and its checkouts see
 * no discounts.
 *
 * @param fingerprintKeyId the ID of the fingerprint key, recorded with every fingerprint
 * @param fingerprintKey at least 32 random bytes, Base64, from the secrets manager
 * ({@code PROMOTIONS_FINGERPRINT_KEY}): the server secret of the Idempotency-Key fingerprints.
 * Required in staging and production; the local and test profiles generate a throwaway one.
 * @param previousFingerprintKeyId during a rotation, the ID of the previous key
 * @param previousFingerprintKey during a rotation, the previous key
 * ({@code PROMOTIONS_PREVIOUS_FINGERPRINT_KEY})
 * @param idempotencyKeyRetention how long a request's Idempotency-Key replays its first answer.
 * OPEN-QUESTION (P1.Q0-C, https://github.com/zekariass/home-service/pull/98; fulfilment.yaml
 * IdempotencyKey, Q16): no shared Idempotency-Key convention is merged. ILLUSTRATIVE placeholder:
 * 24 hours, fulfilment's {@code idempotencyKeyRetentionHours}.
 * @param markets the per-market settings, by market code
 */
@ConfigurationProperties("home-service.promotions")
record PromotionsProperties(@Nullable String fingerprintKeyId, @Nullable String fingerprintKey,
		@Nullable String previousFingerprintKeyId, @Nullable String previousFingerprintKey,
		@DefaultValue("24h") Duration idempotencyKeyRetention, @DefaultValue Map<String, Market> markets) {

	PromotionsProperties {
		markets = Map.copyOf(markets);
		markets.forEach((code, market) -> market.check(code));
	}

	/**
	 * Checks each configured market that is active against its currency (start-up, once the market
	 * table can be read). A market that becomes active later is not checked here: until its minimum
	 * is corrected, reading its discount settings fails (an {@link ArithmeticException}), so it never
	 * calculates with a misaligned minimum.
	 * @throws IllegalStateException if a market's minimum has more decimals than its currency allows
	 */
	void checkCurrencies(List<MarketView> activeMarkets, CurrencyDefinitions currencies) {
		for (MarketView market : activeMarkets) {
			Market settings = this.markets.get(market.code());
			if (settings != null) {
				settings.checkCurrency(market.code(), currencies.require(market.defaultCurrency().code()));
			}
		}
	}

	/** The settings of the market with this code, if it has any. */
	Optional<Market> market(String code) {
		return Optional.ofNullable(this.markets.get(code));
	}

	@Override
	public String toString() {
		return "PromotionsProperties[fingerprintKeyId=" + this.fingerprintKeyId + ", previousFingerprintKeyId="
				+ this.previousFingerprintKeyId + ", idempotencyKeyRetention=" + this.idempotencyKeyRetention
				+ ", markets=" + this.markets.keySet() + "]";
	}

	/**
	 * One market's settings (promotions.yaml CONFIGURATION), every value ILLUSTRATIVE until D13.
	 * @param discountHold how long a held discount lasts before it lapses ({@code discountHoldMinutes}).
	 * OPEN-QUESTION (P1.Q0-C, Q9; https://github.com/zekariass/home-service/pull/98): placeholder 30
	 * minutes.
	 * @param codesPerInvoice how many promotion codes one invoice may hold or have applied.
	 * OPEN-QUESTION (P1.Q0-C, Q3; https://github.com/zekariass/home-service/pull/98): placeholder 1.
	 * @param minimumAmountToPay what the discounts of an invoice together always leave to pay, in the
	 * market's currency at its exact decimals, for example one major unit. OPEN-QUESTION (P1.Q0-C,
	 * Q8; https://github.com/zekariass/home-service/pull/98): placeholder, one major unit.
	 * @param discountRounding how a percentage discount is rounded to the currency's minor unit.
	 * OPEN-QUESTION (P1.Q0-C, Q10; https://github.com/zekariass/home-service/pull/98): placeholder
	 * DOWN, so a discount never exceeds its percentage.
	 * @param codeAttemptsPerHour promotion codes a customer may try per hour, right or wrong (an API
	 * limit, 429 beyond it). OPEN-QUESTION (P1.Q0-C, https://github.com/zekariass/home-service/pull/98):
	 * the contract names the limit but not its value; ILLUSTRATIVE placeholder 10, until load-tested.
	 * @param creditWithCode whether service credit may be used on an invoice that has a promotion code
	 * (after it). OPEN-QUESTION (P1.Q0-C, Q3; https://github.com/zekariass/home-service/pull/98):
	 * placeholder true. Unset, false: credit is never combined with a code.
	 * @param goodwillCreditExpiryDays how long a goodwill grant can be spent, counted from its
	 * activation. OPEN-QUESTION (P1.Q0-C, Q17; https://github.com/zekariass/home-service/pull/98):
	 * placeholder 90.
	 * @param guaranteeCreditExpiryDays the same for support's guarantee remedies. OPEN-QUESTION
	 * (P1.Q0-C, Q17, Q20; https://github.com/zekariass/home-service/pull/98): placeholder 90.
	 * @param goodwillApprovalThreshold the largest goodwill grant that is ACTIVE at once, in the
	 * market's currency at its exact decimals; above it, a checker approves. OPEN-QUESTION (P1.Q0-C,
	 * Q18; https://github.com/zekariass/home-service/pull/98): the contract names no value;
	 * ILLUSTRATIVE placeholder.
	 * @param creditExpiryReminderDays how long before a grant's expiry the reminder event is
	 * published. OPEN-QUESTION (P1.Q0-C, Q17; https://github.com/zekariass/home-service/pull/98):
	 * placeholder 7.
	 * @param listedGrantDays how long a finished grant (EXHAUSTED, EXPIRED, REVOKED) is still listed to
	 * the customer, counted from its creation. ILLUSTRATIVE placeholder 365 (promotions.yaml
	 * CONFIGURATION).
	 */
	record Market(Duration discountHold, int codesPerInvoice, String minimumAmountToPay, RoundingMode discountRounding,
			int codeAttemptsPerHour, boolean creditWithCode, int goodwillCreditExpiryDays, int guaranteeCreditExpiryDays,
			String goodwillApprovalThreshold, int creditExpiryReminderDays, int listedGrantDays) {

		Market {
			Objects.requireNonNull(discountHold, "discountHold");
			Objects.requireNonNull(minimumAmountToPay, "minimumAmountToPay");
			Objects.requireNonNull(discountRounding, "discountRounding");
			Objects.requireNonNull(goodwillApprovalThreshold, "goodwillApprovalThreshold");
		}

		void check(String code) {
			if (this.discountHold.isNegative() || this.discountHold.isZero()) {
				throw new IllegalStateException("home-service.promotions.markets." + code + ".discount-hold must be positive");
			}
			if (this.codesPerInvoice < 1 || this.codeAttemptsPerHour < 1) {
				throw new IllegalStateException("home-service.promotions.markets." + code
						+ ".codes-per-invoice and code-attempts-per-hour must be at least 1");
			}
			if (!this.minimumAmountToPay.matches("\\d+(\\.\\d+)?")) {
				throw new IllegalStateException(
						"home-service.promotions.markets." + code + ".minimum-amount-to-pay must be a plain decimal amount");
			}
			if (new BigDecimal(this.minimumAmountToPay).signum() <= 0) {
				throw new IllegalStateException(
						"home-service.promotions.markets." + code + ".minimum-amount-to-pay must be positive");
			}
			if (!this.goodwillApprovalThreshold.matches("\\d+(\\.\\d+)?")
					|| new BigDecimal(this.goodwillApprovalThreshold).signum() <= 0) {
				throw new IllegalStateException("home-service.promotions.markets." + code
						+ ".goodwill-approval-threshold must be a positive plain decimal amount");
			}
			for (int days : new int[] { this.goodwillCreditExpiryDays, this.guaranteeCreditExpiryDays,
					this.creditExpiryReminderDays, this.listedGrantDays }) {
				if (days < 1 || days > 3650) {
					throw new IllegalStateException("home-service.promotions.markets." + code
							+ ": the service credit periods in days must be 1 to 3650");
				}
			}
		}

		/** The goodwill approval threshold in the market's currency, aligned to its decimals. */
		Money goodwillApprovalThreshold(CurrencyDefinition currency) {
			return Money.of(new BigDecimal(this.goodwillApprovalThreshold), currency.code()).requireAligned(currency);
		}

		/**
		 * Checks the minimum against the market's currency, which the binding cannot know: it may
		 * have no more decimals than the currency's minor unit.
		 */
		void checkCurrency(String code, CurrencyDefinition currency) {
			try {
				Money.of(new BigDecimal(this.minimumAmountToPay), currency.code()).requireAligned(currency);
			}
			catch (ArithmeticException misaligned) {
				throw new IllegalStateException("home-service.promotions.markets." + code + ".minimum-amount-to-pay "
						+ this.minimumAmountToPay + " has more decimals than " + currency.code() + " allows ("
						+ currency.exponent() + ")", misaligned);
			}
			try {
				goodwillApprovalThreshold(currency);
			}
			catch (ArithmeticException misaligned) {
				throw new IllegalStateException("home-service.promotions.markets." + code + ".goodwill-approval-threshold "
						+ this.goodwillApprovalThreshold + " has more decimals than " + currency.code() + " allows ("
						+ currency.exponent() + ")", misaligned);
			}
		}

	}

}
