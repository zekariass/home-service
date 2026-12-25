package com.homeservice.api.booking.web;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.booking.OfferAcceptanceView;
import com.homeservice.api.booking.OfferStatus;
import com.homeservice.api.booking.OfferVersionView;
import com.homeservice.api.booking.OfferView;
import com.homeservice.api.booking.PolicyRef;
import com.homeservice.api.booking.ProviderArrangementKind;
import com.homeservice.api.booking.ScopeItem;
import com.homeservice.api.pricing.PriceCondition;
import com.homeservice.api.pricing.PriceLine;
import com.homeservice.api.pricing.PriceRuleType;
import com.homeservice.api.pricing.PriceSnapshotView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyAmount;


/** Offer responses of the booking API (contract booking.yaml). */
final class OfferResponses {

	private OfferResponses() {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Name(String language, String name) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Scope(String code, List<Name> names) {

		static List<Scope> from(List<ScopeItem> items) {
			return items.stream()
				.map(item -> new Scope(item.code(),
						item.names().stream().map(name -> new Name(name.language(), name.name())).toList()))
				.toList();
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Policy(PolicyKind kind, String key, int version) {

		static List<Policy> from(List<PolicyRef> policies) {
			return policies.stream().map(policy -> new Policy(policy.kind(), policy.key(), policy.version())).toList();
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record PriceBookRef(String key, int version) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerLine(String rule, PriceRuleType type, List<Name> labels, @Nullable Long quantity,
			@Nullable MoneyAmount unitAmount, @Nullable String percent, MoneyAmount amount, boolean informational) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminLine(@Nullable String rule, PriceRuleType type, @Nullable List<Name> labels, @Nullable Long quantity,
			@Nullable MoneyAmount unitAmount, @Nullable String percent, MoneyAmount amount, boolean informational,
			@Nullable Boolean withheld) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerPrice(UUID snapshotId, MoneyAmount total, List<CustomerLine> lines, PriceBookRef priceBook,
			Set<PriceCondition> conditions, Instant pricedAt) {

		static CustomerPrice from(PriceSnapshotView price, Amounts money) {
			List<CustomerLine> lines = price.quote().lines().stream()
				.map(line -> new CustomerLine(line.rule(), line.type(), labels(line), line.quantity(),
						(line.unitAmount() != null) ? money.of(line.unitAmount()) : null, percent(line),
						money.of(line.amount()), line.informational()))
				.toList();
			return new CustomerPrice(price.id(), money.of(price.quote().total()), lines, bookOf(price),
					price.conditions(), price.pricedAt());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminPrice(UUID snapshotId, MoneyAmount total, List<AdminLine> lines, PriceBookRef priceBook,
			Set<PriceCondition> conditions, Instant pricedAt) {

		static AdminPrice from(PriceSnapshotView price, boolean withheld, Amounts money) {
			List<AdminLine> lines = price.quote().lines().stream()
				.map(line -> withheld
						? new AdminLine(null, line.type(), null, null, null, null, money.of(line.amount()),
								line.informational(), true)
						: new AdminLine(line.rule(), line.type(), labels(line), line.quantity(),
								(line.unitAmount() != null) ? money.of(line.unitAmount()) : null, percent(line),
								money.of(line.amount()), line.informational(), null))
				.toList();
			return new AdminPrice(price.id(), money.of(price.quote().total()), lines, bookOf(price),
					price.conditions(), price.pricedAt());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerArrangement(ProviderArrangementKind kind) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminArrangement(ProviderArrangementKind kind, @Nullable UUID providerId) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerVersion(int version, OfferStatus status, AgreementKind agreementKind, String serviceCode,
			String variantCode, ScheduleBody schedule, String timeZone, RequestResponses.CustomerAnsweredForm form,
			CustomerPrice price, List<Scope> inclusions, List<Scope> exclusions, List<Policy> policies,
			CustomerArrangement providerArrangement, @Nullable String messageToCustomer, Instant sentAt,
			Instant expiresAt, @Nullable Instant decidedAt, @Nullable String rejectionReason,
			@Nullable String withdrawalMessage) {

		static CustomerVersion from(OfferVersionView version, Amounts money) {
			if (version.sentAt() == null || version.expiresAt() == null) {
				throw new IllegalStateException("A customer is shown only versions that were sent");
			}
			return new CustomerVersion(version.number(), version.status(), version.agreementKind(),
					version.serviceCode(), version.variantCode(), ScheduleBody.from(version.schedule()),
					version.timeZone().getId(), RequestResponses.CustomerAnsweredForm.from(version.form()),
					CustomerPrice.from(version.price(), money), Scope.from(version.inclusions()),
					Scope.from(version.exclusions()), Policy.from(version.policies()),
					new CustomerArrangement(version.providerArrangement().kind()), version.messageToCustomer(),
					version.sentAt(), version.expiresAt(), version.decidedAt(), version.rejectionReason(),
					version.withdrawalMessage());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminVersion(int version, OfferStatus status, AgreementKind agreementKind, String serviceCode,
			String variantCode, ScheduleBody schedule, String timeZone, RequestResponses.AdminAnsweredForm form,
			AdminPrice price, List<Scope> inclusions, List<Scope> exclusions, List<Policy> policies,
			AdminArrangement providerArrangement, @Nullable String messageToCustomer, Instant createdAt,
			UUID createdByStaffId, @Nullable Instant sentAt, @Nullable Instant expiresAt, @Nullable Instant decidedAt,
			@Nullable String rejectionReason, @Nullable String withdrawalReason, @Nullable String withdrawalMessage) {

		static AdminVersion from(OfferVersionView version, Amounts money) {
			return new AdminVersion(version.number(), version.status(), version.agreementKind(),
					version.serviceCode(), version.variantCode(), ScheduleBody.from(version.schedule()),
					version.timeZone().getId(), RequestResponses.AdminAnsweredForm.from(version.form()),
					AdminPrice.from(version.price(), version.priceLinesWithheld(), money),
					Scope.from(version.inclusions()), Scope.from(version.exclusions()),
					Policy.from(version.policies()), new AdminArrangement(version.providerArrangement().kind(),
							version.providerArrangement().providerId()),
					version.messageToCustomer(), version.createdAt(), version.createdByStaffId(), version.sentAt(),
					version.expiresAt(), version.decidedAt(), version.rejectionReason(), version.withdrawalReason(),
					version.withdrawalMessage());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerOffer(UUID id, String reference, UUID requestId, int latestVersion,
			@Nullable Integer acceptableVersion, List<CustomerVersion> versions, Instant createdAt) {

		static CustomerOffer from(OfferView offer, Amounts money) {
			return new CustomerOffer(offer.id(), offer.reference(), offer.requestId(), offer.latestVersion(),
					offer.acceptableVersion().orElse(null),
					offer.versions().stream().map(version -> CustomerVersion.from(version, money)).toList(),
					offer.createdAt());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminOffer(UUID id, String reference, UUID requestId, int latestVersion,
			@Nullable Integer acceptableVersion, @Nullable Integer draftVersion, List<AdminVersion> versions,
			Instant createdAt, long lockVersion) {

		static AdminOffer from(OfferView offer, Amounts money) {
			return new AdminOffer(offer.id(), offer.reference(), offer.requestId(), offer.latestVersion(),
					offer.acceptableVersion().orElse(null), offer.draftVersion().orElse(null),
					offer.versions().stream().map(version -> AdminVersion.from(version, money)).toList(),
					offer.createdAt(), offer.lockVersion());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record CustomerOfferList(List<CustomerOffer> items) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminOfferList(List<AdminOffer> items) {

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AcceptedAgreement(UUID id, String reference, AgreementKind kind, AgreementStatus status) {

		static AcceptedAgreement from(AgreementView agreement) {
			return new AcceptedAgreement(agreement.id(), agreement.reference(), agreement.kind(), agreement.status());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FirstInvoice(UUID id, InvoiceStatus status, @Nullable String number, MoneyAmount total,
			MoneyAmount balance, @Nullable Instant dueAt) {

		static FirstInvoice from(InvoiceView invoice, Amounts money) {
			return new FirstInvoice(invoice.id(), invoice.status(), invoice.number(), money.of(invoice.total()),
					money.of(invoice.balance()), invoice.dueAt());
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record OfferAcceptance(UUID offerId, int offerVersion, Instant acceptedAt, AcceptedAgreement agreement,
			FirstInvoice invoice, Instant paymentDueBy) {

		static OfferAcceptance from(OfferAcceptanceView acceptance, Amounts money) {
			return new OfferAcceptance(acceptance.offerId(), acceptance.offerVersion(), acceptance.acceptedAt(),
					AcceptedAgreement.from(acceptance.agreement()), FirstInvoice.from(acceptance.invoice(), money),
					acceptance.paymentDueBy());
		}

	}

	/**
	 * Converts {@link Money} to the contract's {@link MoneyAmount}. A named type rather than a
	 * {@code Function<Money, MoneyAmount>}, so no web member's type mentions {@link Money}
	 * ({@code MoneyBoundaryTests}).
	 */
	@FunctionalInterface
	interface Amounts {

		MoneyAmount of(Money money);

	}

	/** Money as the contract writes it, with its currency's decimals. */
	static Amounts money(CurrencyDefinitions currencies) {
		return amount -> MoneyAmount.of(amount, currencies.require(amount.currency()));
	}

	private static List<Name> labels(PriceLine line) {
		return line.labels().entrySet().stream().map(entry -> new Name(entry.getKey(), entry.getValue())).toList();
	}

	private static @Nullable String percent(PriceLine line) {
		return (line.percent() != null) ? line.percent().stripTrailingZeros().toPlainString() : null;
	}

	private static PriceBookRef bookOf(PriceSnapshotView price) {
		return new PriceBookRef(price.quote().priceBook().ref().key(), price.quote().priceBook().ref().number());
	}

}
