package com.homeservice.api.promotions.web;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.promotions.DiscountCap;
import com.homeservice.api.promotions.DiscountReleaseReason;
import com.homeservice.api.promotions.DiscountType;
import com.homeservice.api.promotions.DiscountableItem;
import com.homeservice.api.promotions.GoodwillReason;
import com.homeservice.api.promotions.InvoiceDiscountKind;
import com.homeservice.api.promotions.InvoiceDiscountPage;
import com.homeservice.api.promotions.InvoiceDiscountStatus;
import com.homeservice.api.promotions.InvoiceDiscountView;
import com.homeservice.api.promotions.InvoiceDiscountsView;
import com.homeservice.api.promotions.PromotionKind;
import com.homeservice.api.promotions.PromotionName;
import com.homeservice.api.promotions.PromotionPage;
import com.homeservice.api.promotions.PromotionStatus;
import com.homeservice.api.promotions.PromotionTerms;
import com.homeservice.api.promotions.PromotionView;
import com.homeservice.api.promotions.RevocationReason;
import com.homeservice.api.promotions.ServiceCreditGrantStatus;
import com.homeservice.api.promotions.ServiceCreditGrantView;
import com.homeservice.api.promotions.ServiceCreditSource;
import com.homeservice.api.promotions.ServiceCreditsView;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.MoneyAmount;

/** The response bodies of promotions.yaml, mapped by hand from the module's views. */
final class PromotionsResponses {

	private PromotionsResponses() {
	}

	/** promotions.yaml FundedBy: always the platform (Design §6.8, §10.9). */
	enum FundedBy {

		PLATFORM

	}

	/** catalogue.yaml CatalogueName. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record NameResponse(String language, String name) {

		static List<NameResponse> from(List<PromotionName> names) {
			return names.stream().map(name -> new NameResponse(name.language(), name.name())).toList();
		}

	}

	/** promotions.yaml InvoiceDiscount. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record InvoiceDiscountResponse(UUID id, InvoiceDiscountKind kind, InvoiceDiscountStatus status, @Nullable String code,
			@Nullable List<NameResponse> names, MoneyAmount amount, @Nullable DiscountCap cappedBy,
			@Nullable Instant heldUntil, @Nullable String creditNoteNumber, FundedBy fundedBy) {

		static InvoiceDiscountResponse from(InvoiceDiscountView view, CurrencyDefinitions currencies) {
			return new InvoiceDiscountResponse(view.id(), view.kind(), view.status(), view.code(),
					view.names().isEmpty() ? null : NameResponse.from(view.names()),
					MoneyAmount.of(view.amount(), currencies.require(view.amount().currency())), view.cappedBy(),
					(view.status() == InvoiceDiscountStatus.HELD) ? view.heldUntil() : null, view.creditNoteNumber(),
					FundedBy.PLATFORM);
		}

	}

	/** promotions.yaml InvoiceDiscounts. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record InvoiceDiscountsResponse(UUID invoiceId, MoneyAmount balance, MoneyAmount held, MoneyAmount amountToPay,
			List<InvoiceDiscountResponse> discounts, @Nullable MoneyAmount creditAvailable, boolean canApplyCode,
			boolean canUseCredit) {

		static InvoiceDiscountsResponse from(InvoiceDiscountsView view, CurrencyDefinitions currencies) {
			var currency = currencies.require(view.balance().currency());
			return new InvoiceDiscountsResponse(view.invoiceId(), MoneyAmount.of(view.balance(), currency),
					MoneyAmount.of(view.held(), currency), MoneyAmount.of(view.amountToPay(), currency),
					view.discounts().stream().map(discount -> InvoiceDiscountResponse.from(discount, currencies)).toList(),
					(view.creditAvailable() == null) ? null : MoneyAmount.of(view.creditAvailable(), currency),
					view.canApplyCode(), view.canUseCredit());
		}

	}

	/** promotions.yaml PromotionDiscount. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record DiscountResponse(DiscountType type, @Nullable String percent, @Nullable MoneyAmount maximumDiscount,
			@Nullable MoneyAmount amount) {

		static DiscountResponse from(PromotionTerms.Discount discount, CurrencyDefinitions currencies) {
			return new DiscountResponse(discount.type(),
					(discount.percent() == null) ? null : discount.percent().stripTrailingZeros().toPlainString(),
					wire(discount.maximumDiscount(), currencies), wire(discount.amount(), currencies));
		}

	}

	/** promotions.yaml PromotionEligibility. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record EligibilityResponse(boolean firstBookingOnly, List<String> serviceCodes, @Nullable MoneyAmount minimumSpend,
			List<DiscountableItem> items) {

		static EligibilityResponse from(PromotionTerms.Eligibility eligibility, CurrencyDefinitions currencies) {
			return new EligibilityResponse(eligibility.firstBookingOnly(), eligibility.serviceCodes(),
					(eligibility.minimumSpend() == null) ? null
							: MoneyAmount.of(eligibility.minimumSpend(), currencies.require(eligibility.minimumSpend().currency())),
					eligibility.items());
		}

	}

	/** promotions.yaml ReferralTerms. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ReferralResponse(MoneyAmount referrerReward, MoneyAmount referredReward, int rewardExpiryDays,
			int claimWindowDays, int maxClaimsPerReferrer) {

		static ReferralResponse from(PromotionTerms.Referral referral, CurrencyDefinitions currencies) {
			return new ReferralResponse(
					MoneyAmount.of(referral.referrerReward(), currencies.require(referral.referrerReward().currency())),
					MoneyAmount.of(referral.referredReward(), currencies.require(referral.referredReward().currency())),
					referral.rewardExpiryDays(), referral.claimWindowDays(), referral.maxClaimsPerReferrer());
		}

	}

	/** promotions.yaml PromotionUsage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record UsageResponse(int held, int applied, MoneyAmount discountApplied) {

		static UsageResponse from(PromotionView.Usage usage, CurrencyDefinitions currencies) {
			return new UsageResponse(usage.held(), usage.applied(), MoneyAmount.of(usage.discountApplied(),
					currencies.require(usage.discountApplied().currency())));
		}

	}

	/** promotions.yaml AdminPromotion. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPromotionResponse(UUID id, String reference, PromotionKind kind, PromotionStatus status,
			List<NameResponse> names, @Nullable String code, @Nullable DiscountResponse discount,
			@Nullable EligibilityResponse eligibility, @Nullable Integer usageLimit, @Nullable Integer usageLimitPerCustomer,
			@Nullable ReferralResponse referral, @Nullable Instant validFrom, @Nullable Instant validUntil,
			FundedBy fundedBy, UsageResponse usage, List<UUID> makerIds, @Nullable Instant submittedAt,
			@Nullable UUID approvedBy, @Nullable Instant approvedAt, long lockVersion, Instant createdAt,
			Instant updatedAt) {

		static AdminPromotionResponse from(PromotionView view, CurrencyDefinitions currencies) {
			PromotionTerms.Discount discount = view.discount();
			PromotionTerms.Eligibility eligibility = view.eligibility();
			PromotionTerms.Referral referral = view.referral();
			return new AdminPromotionResponse(view.id(), view.reference(), view.kind(), view.status(),
					NameResponse.from(view.names()), view.code(),
					(discount == null) ? null : DiscountResponse.from(discount, currencies),
					(eligibility == null) ? null : EligibilityResponse.from(eligibility, currencies), view.usageLimit(),
					view.usageLimitPerCustomer(), (referral == null) ? null : ReferralResponse.from(referral, currencies),
					view.validFrom(), view.validUntil(), FundedBy.PLATFORM, UsageResponse.from(view.usage(), currencies),
					view.makerIds(), view.submittedAt(), view.approvedBy(), view.approvedAt(), view.version(),
					view.createdAt(), view.updatedAt());
		}

	}

	/** promotions.yaml AdminPromotionSummary. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPromotionSummaryResponse(UUID id, String reference, PromotionKind kind, PromotionStatus status,
			List<NameResponse> names, @Nullable String code, @Nullable Instant validFrom, @Nullable Instant validUntil,
			UsageResponse usage) {

		static AdminPromotionSummaryResponse from(PromotionView view, CurrencyDefinitions currencies) {
			return new AdminPromotionSummaryResponse(view.id(), view.reference(), view.kind(), view.status(),
					NameResponse.from(view.names()), view.code(), view.validFrom(), view.validUntil(),
					UsageResponse.from(view.usage(), currencies));
		}

	}

	/** promotions.yaml AdminPromotionPage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPromotionPageResponse(List<AdminPromotionSummaryResponse> items, @Nullable String nextCursor) {

		static AdminPromotionPageResponse from(PromotionPage page, CurrencyDefinitions currencies) {
			return new AdminPromotionPageResponse(
					page.items().stream().map(item -> AdminPromotionSummaryResponse.from(item, currencies)).toList(),
					page.nextCursor());
		}

	}

	/** promotions.yaml AdminInvoiceDiscount. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminInvoiceDiscountResponse(UUID id, UUID invoiceId, UUID payerCustomerId, InvoiceDiscountKind kind,
			InvoiceDiscountStatus status, @Nullable UUID promotionId, @Nullable String code, @Nullable List<UUID> grantIds,
			MoneyAmount amount, @Nullable DiscountCap cappedBy, @Nullable Instant heldUntil, @Nullable UUID creditNoteId,
			@Nullable DiscountReleaseReason releaseReason, FundedBy fundedBy, Instant createdAt) {

		static AdminInvoiceDiscountResponse from(InvoiceDiscountView view, CurrencyDefinitions currencies) {
			return new AdminInvoiceDiscountResponse(view.id(), view.invoiceId(), view.payerCustomerId(), view.kind(),
					view.status(), view.promotionId(), view.code(), view.grantIds().isEmpty() ? null : view.grantIds(),
					MoneyAmount.of(view.amount(), currencies.require(view.amount().currency())), view.cappedBy(),
					view.heldUntil(), view.creditNoteId(), view.releaseReason(), FundedBy.PLATFORM, view.createdAt());
		}

	}

	/** promotions.yaml AdminInvoiceDiscountList. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminInvoiceDiscountListResponse(List<AdminInvoiceDiscountResponse> items) {

		static AdminInvoiceDiscountListResponse from(List<InvoiceDiscountView> views, CurrencyDefinitions currencies) {
			return new AdminInvoiceDiscountListResponse(
					views.stream().map(view -> AdminInvoiceDiscountResponse.from(view, currencies)).toList());
		}

	}

	/** promotions.yaml AdminInvoiceDiscountPage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminInvoiceDiscountPageResponse(List<AdminInvoiceDiscountResponse> items, @Nullable String nextCursor) {

		static AdminInvoiceDiscountPageResponse from(InvoiceDiscountPage page, CurrencyDefinitions currencies) {
			return new AdminInvoiceDiscountPageResponse(
					page.items().stream().map(view -> AdminInvoiceDiscountResponse.from(view, currencies)).toList(),
					page.nextCursor());
		}

	}

	/** promotions.yaml MyServiceCreditGrant: no staff names or notes. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyServiceCreditGrantResponse(UUID id, ServiceCreditSource source, ServiceCreditGrantStatus status,
			MoneyAmount amount, MoneyAmount remaining, Instant grantedAt, Instant expiresAt) {

		static MyServiceCreditGrantResponse from(ServiceCreditGrantView view, CurrencyDefinitions currencies) {
			var currency = currencies.require(view.amount().currency());
			return new MyServiceCreditGrantResponse(view.id(), view.source(), view.status(),
					MoneyAmount.of(view.amount(), currency), MoneyAmount.of(view.remaining(), currency),
					Objects.requireNonNull(view.activatedAt(), "activatedAt"),
					Objects.requireNonNull(view.expiresAt(), "expiresAt"));
		}

	}

	/** promotions.yaml CreditExpiry. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CreditExpiryResponse(MoneyAmount amount, Instant expiresAt) {

		static @Nullable CreditExpiryResponse from(ServiceCreditsView.@Nullable Expiry expiry,
				CurrencyDefinitions currencies) {
			return (expiry == null) ? null
					: new CreditExpiryResponse(
							MoneyAmount.of(expiry.amount(), currencies.require(expiry.amount().currency())),
							expiry.expiresAt());
		}

	}

	/** promotions.yaml MyServiceCredits. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MyServiceCreditsResponse(MoneyAmount available, MoneyAmount held, @Nullable CreditExpiryResponse nextExpiry,
			List<MyServiceCreditGrantResponse> grants) {

		static MyServiceCreditsResponse from(ServiceCreditsView view, CurrencyDefinitions currencies) {
			var currency = currencies.require(view.available().currency());
			return new MyServiceCreditsResponse(MoneyAmount.of(view.available(), currency),
					MoneyAmount.of(view.held(), currency), CreditExpiryResponse.from(view.nextExpiry(), currencies),
					view.grants().stream().map(grant -> MyServiceCreditGrantResponse.from(grant, currencies)).toList());
		}

	}

	/** promotions.yaml AdminServiceCreditGrant: whether a note exists, never its text. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminServiceCreditGrantResponse(UUID id, UUID customerId, ServiceCreditSource source,
			ServiceCreditGrantStatus status, MoneyAmount amount, MoneyAmount remaining, MoneyAmount held,
			@Nullable GoodwillReason reason, @Nullable UUID sourceReference, @Nullable UUID grantedBy,
			@Nullable UUID approvedBy, @Nullable Instant expiresAt, @Nullable RevocationReason revocationReason,
			@Nullable Boolean hasNote, FundedBy fundedBy, long lockVersion, Instant createdAt) {

		static AdminServiceCreditGrantResponse from(ServiceCreditGrantView view, CurrencyDefinitions currencies) {
			var currency = currencies.require(view.amount().currency());
			return new AdminServiceCreditGrantResponse(view.id(), view.customerId(), view.source(), view.status(),
					MoneyAmount.of(view.amount(), currency), MoneyAmount.of(view.remaining(), currency),
					MoneyAmount.of(view.held(), currency), view.reason(), view.sourceReference(), view.grantedBy(),
					view.approvedBy(), view.expiresAt(), view.revocationReason(), view.hasNote(), FundedBy.PLATFORM,
					view.version(), view.createdAt());
		}

	}

	/** promotions.yaml AdminServiceCredits. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminServiceCreditsResponse(UUID customerId, MoneyAmount available, MoneyAmount held,
			List<AdminServiceCreditGrantResponse> grants) {

		static AdminServiceCreditsResponse from(ServiceCreditsView view, CurrencyDefinitions currencies) {
			var currency = currencies.require(view.available().currency());
			return new AdminServiceCreditsResponse(view.customerId(), MoneyAmount.of(view.available(), currency),
					MoneyAmount.of(view.held(), currency),
					view.grants().stream().map(grant -> AdminServiceCreditGrantResponse.from(grant, currencies)).toList());
		}

	}

	private static @Nullable MoneyAmount wire(com.homeservice.api.shared.money.@Nullable Money money,
			CurrencyDefinitions currencies) {
		return (money == null) ? null : MoneyAmount.of(money, currencies.require(money.currency()));
	}

}
