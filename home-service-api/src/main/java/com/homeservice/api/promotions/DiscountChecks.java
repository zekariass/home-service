package com.homeservice.api.promotions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionCounters.GrantShare;
import com.homeservice.api.promotions.persistence.PromotionCounters.LineShare;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * Whether an invoice takes discounts, and which of its held discounts, codes and service credit,
 * are valid now (promotions.yaml USAGE LIMITS, ATTEMPT START ORDER step 5). A hold is valid while it is HELD and before its
 * {@code heldUntil}, its promotion is ACTIVE and within its validity, its invoice still takes
 * discounts, its payer is still a first-time payer if the code requires one, and it would still be
 * calculated at exactly its amount, after the invoice's applied discounts and its valid holds
 * before it (in ID order). A hold that lapsed is never re-held silently: it is invalid, and
 * released by its timer, by the next code applied on the invoice, or when the invoice closes.
 * Plain reads: the caller decides what to lock.
 */
@Component
class DiscountChecks {

	/** The statuses in which an invoice takes a discount (with nothing paid on it). */
	static final Set<InvoiceStatus> DISCOUNTABLE = EnumSet.of(InvoiceStatus.ISSUED, InvoiceStatus.DUE,
			InvoiceStatus.OVERDUE);

	private final PromotionsProperties properties;

	private final PromotionRecords records;

	private final InvoiceService invoices;

	private final PromotionCounters counters;

	private final ServiceCreditGrantRepository grants;

	DiscountChecks(PromotionsProperties properties, PromotionRecords records, InvoiceService invoices,
			PromotionCounters counters, ServiceCreditGrantRepository grants) {
		this.properties = properties;
		this.records = records;
		this.invoices = invoices;
		this.counters = counters;
		this.grants = grants;
	}

	/** Whether the invoice takes a discount now, by its own state: it owes, and nothing is paid. */
	static boolean discountable(InvoiceView invoice) {
		return DISCOUNTABLE.contains(invoice.status()) && invoice.paid().isZero() && invoice.balance().isPositive();
	}

	/** The market's settings, if it takes promotion codes. */
	Optional<PromotionsProperties.Market> market() {
		return this.properties.market(this.records.market().code());
	}

	/** The settings the calculation uses for an invoice, if the market takes promotion codes. */
	Optional<DiscountRules.Settings> settings(InvoiceView invoice) {
		return market().map(market -> {
			CurrencyDefinition currency = this.records.currency(invoice.currency());
			Money minimum = Money.of(new BigDecimal(market.minimumAmountToPay()), invoice.currency())
				.requireAligned(currency);
			return new DiscountRules.Settings(minimum, market.discountRounding(), currency);
		});
	}

	/** The code's discount terms. */
	static DiscountRules.Terms terms(PromotionEntity promotion) {
		return new DiscountRules.Terms(java.util.Objects.requireNonNull(promotion.getDiscountType(), "discountType"),
				promotion.getDiscountPercent(), promotion.getMaximumDiscount(), promotion.getFixedAmount(),
				promotion.getMinimumSpend(), new HashSet<>(PromotionCodec.items(promotion.getEligibilityItems())));
	}

	/** Whether the promotion takes new holds and commits now: ACTIVE and within its validity. */
	static boolean usable(PromotionEntity promotion, Instant now) {
		Instant from = promotion.getValidFrom();
		Instant until = promotion.getValidUntil();
		return promotion.getStatus() == PromotionStatus.ACTIVE && promotion.getKind() == PromotionKind.CODE
				&& (from == null || !now.isBefore(from)) && (until == null || now.isBefore(until));
	}

	/**
	 * Whether the payer has an invoice in the market that a payment has paid or partly paid.
	 * "First booking" is promotions.yaml's rule (Q4, decided with D13): a paid booking of any
	 * agreement of the payer, business accounts' included.
	 */
	boolean hasPaidBooking(UUID payerCustomerId) {
		return !this.invoices.agreementIdsPaidBy(payerCustomerId).isEmpty();
	}

	/**
	 * The invoice's held discounts that are valid now ({@link #validHolds(InvoiceView, List,
	 * Function, Map, Map, Function, Instant) below}), reading their line shares, their grant
	 * reservations and the grants (plain reads, in the caller's transaction).
	 * @param promotions the promotions of the discounts, by ID
	 */
	List<InvoiceDiscountEntity> validHolds(InvoiceView invoice, List<InvoiceDiscountEntity> discounts,
			Function<UUID, @Nullable PromotionEntity> promotions, Instant now) {
		List<UUID> ids = discounts.stream().map(InvoiceDiscountEntity::id).toList();
		Map<UUID, List<GrantShare>> reservations = this.counters.grantsOf(discounts.stream()
			.filter(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
			.map(InvoiceDiscountEntity::id)
			.toList());
		Map<UUID, ServiceCreditGrantEntity> byId = new HashMap<>();
		this.grants
			.findAllById(reservations.values().stream().flatMap(List::stream).map(GrantShare::grantId).distinct().toList())
			.forEach(grant -> byId.put(grant.id(), grant));
		return validHolds(invoice, discounts, promotions, this.counters.linesOf(ids), reservations, byId::get, now);
	}

	/**
	 * The invoice's held discounts that are valid now: its codes in ID order, then its service
	 * credit (credit applies after the code, promotions.yaml STACKING AND AMOUNTS).
	 * <p>
	 * A code's hold is valid while it would still be calculated at exactly its amount. A credit
	 * hold is valid while every grant it reserves is ACTIVE, the payer's, and before its expiry, its
	 * reservations add up to its amount, it may still combine with the invoice's codes
	 * ({@code creditWithCode}), and the calculation would still allow its whole amount (its base and
	 * the floor are what may have shrunk; the credit itself is reserved).
	 * @param discounts the invoice's HELD and APPLIED discounts (others are ignored)
	 * @param promotions the promotions of the discounts, by ID
	 * @param lines the line shares of the discounts, by discount ID
	 * @param reservations the grant shares of the credit discounts, by discount ID
	 * @param grants the grants they reserve, by ID
	 */
	List<InvoiceDiscountEntity> validHolds(InvoiceView invoice, List<InvoiceDiscountEntity> discounts,
			Function<UUID, @Nullable PromotionEntity> promotions, Map<UUID, List<LineShare>> lines,
			Map<UUID, List<GrantShare>> reservations, Function<UUID, @Nullable ServiceCreditGrantEntity> grants,
			Instant now) {
		Optional<PromotionsProperties.Market> market = market();
		Optional<DiscountRules.Settings> settings = settings(invoice);
		if (!discountable(invoice) || market.isEmpty() || settings.isEmpty()) {
			return List.of();
		}
		List<DiscountRules.OtherDiscount> before = new ArrayList<>();
		boolean codes = false;
		for (InvoiceDiscountEntity discount : discounts) {
			if (discount.getStatus() == InvoiceDiscountStatus.APPLIED) {
				before.add(new DiscountRules.OtherDiscount(discount.getAmount(), true,
						lines.getOrDefault(discount.id(), List.of())));
				codes |= discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE;
			}
		}
		Boolean paidBefore = null;
		List<InvoiceDiscountEntity> valid = new ArrayList<>();
		for (InvoiceDiscountEntity discount : held(discounts, InvoiceDiscountKind.PROMOTION_CODE)) {
			UUID promotionId = discount.getPromotionId();
			PromotionEntity promotion = (promotionId == null) ? null : promotions.apply(promotionId);
			if (promotion == null || !heldForPayer(invoice, discount, now) || !usable(promotion, now)) {
				continue;
			}
			if (Boolean.TRUE.equals(promotion.getEligibilityFirstBooking())) {
				if (paidBefore == null) {
					paidBefore = hasPaidBooking(invoice.payerCustomerId());
				}
				if (paidBefore) {
					continue;
				}
			}
			DiscountRules.Outcome outcome = DiscountRules.calculate(invoice, terms(promotion), before, settings.get());
			if (outcome instanceof DiscountRules.Discount calculated && calculated.amount().equals(discount.getAmount())) {
				valid.add(discount);
				codes = true;
				before.add(new DiscountRules.OtherDiscount(discount.getAmount(), false,
						lines.getOrDefault(discount.id(), List.of())));
			}
		}
		for (InvoiceDiscountEntity discount : held(discounts, InvoiceDiscountKind.SERVICE_CREDIT)) {
			if (!heldForPayer(invoice, discount, now) || (codes && !market.get().creditWithCode())
					|| !reservedNow(discount, reservations.getOrDefault(discount.id(), List.of()), grants, now)) {
				continue;
			}
			DiscountRules.Outcome outcome = DiscountRules.calculateCredit(invoice, before, settings.get(),
					discount.getAmount(), discount.getRequestedMaximum());
			if (outcome instanceof DiscountRules.Discount calculated && calculated.amount().equals(discount.getAmount())) {
				valid.add(discount);
				before.add(new DiscountRules.OtherDiscount(discount.getAmount(), false,
						lines.getOrDefault(discount.id(), List.of())));
			}
		}
		return valid;
	}

	private static List<InvoiceDiscountEntity> held(List<InvoiceDiscountEntity> discounts, InvoiceDiscountKind kind) {
		return discounts.stream()
			.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.HELD && discount.getKind() == kind)
			.sorted(Comparator.comparing(InvoiceDiscountEntity::id))
			.toList();
	}

	/** Held for the invoice's payer, in its currency, and before its hold time. */
	private static boolean heldForPayer(InvoiceView invoice, InvoiceDiscountEntity discount, Instant now) {
		return now.isBefore(discount.getHeldUntil()) && discount.getPayerCustomerId().equals(invoice.payerCustomerId())
				&& discount.getAmount().currency().equals(invoice.currency());
	}

	/**
	 * Whether every grant the credit discount reserves can still be spent: ACTIVE, the payer's,
	 * before its expiry, and the reservations add up to the discount's amount.
	 */
	static boolean reservedNow(InvoiceDiscountEntity discount, List<GrantShare> shares,
			Function<UUID, @Nullable ServiceCreditGrantEntity> grants, Instant now) {
		if (shares.isEmpty()) {
			return false;
		}
		Money reserved = Money.zero(discount.getAmount().currency());
		for (GrantShare share : shares) {
			ServiceCreditGrantEntity grant = grants.apply(share.grantId());
			Instant expiresAt = (grant == null) ? null : grant.getExpiresAt();
			// Defence in depth: a hold only ever reserves the payer's own ACTIVE grants, and a grant that
			// ends releases its holds; this re-check keeps a hold that somehow outlived that from counting.
			if (grant == null || grant.getStatus() != ServiceCreditGrantStatus.ACTIVE || expiresAt == null
					|| !now.isBefore(expiresAt) || !grant.getCustomerId().equals(discount.getPayerCustomerId())) {
				return false;
			}
			reserved = reserved.plus(Money.of(share.amount(), reserved.currency()));
		}
		return reserved.equals(discount.getAmount());
	}

	/** The total of these discounts, in the invoice's currency. */
	static Money total(InvoiceView invoice, List<InvoiceDiscountEntity> discounts) {
		return discounts.stream().map(InvoiceDiscountEntity::getAmount).reduce(Money.zero(invoice.currency()), Money::plus);
	}

}
