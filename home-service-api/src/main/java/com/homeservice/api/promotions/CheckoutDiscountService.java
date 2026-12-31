package com.homeservice.api.promotions;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.billing.CheckoutService;
import com.homeservice.api.billing.InvoiceNotFoundException;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionCounters.GrantShare;
import com.homeservice.api.promotions.persistence.PromotionCounters.LineShare;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.PromotionRepository;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timers;

/**
 * The checkout's discount panel for the invoice's payer (promotions.yaml listMyInvoiceDiscounts,
 * applyMyPromotionCode, applyMyServiceCredit, removeMyInvoiceDiscount; WHERE A DISCOUNT APPEARS,
 * USAGE LIMITS, STACKING AND AMOUNTS).
 * <p>
 * <b>Credit after the code.</b> Service credit is calculated on what the invoice's codes leave. A
 * credit hold reserves parts of the payer's grants, soonest expiry first (Q17); holding a code
 * recalculates the invoice's credit hold in the same transaction (the old one released
 * {@code REPLACED}, a new one held with the same {@code maximumAmount}), so credit always follows
 * the code.
 * <p>
 * <b>Locks.</b> Applying and removing start at LOCK ORDER step 3 (the payer's credit account) and
 * never take a billing lock: whether an attempt of the invoice is under way is a plain read through
 * billing's published API, a best-effort check, as the contract describes. A use of a code is held
 * by one conditional UPDATE of its counter and then of the customer's (step 4), so no ordering of
 * concurrent checkouts exceeds a limit. Applying first releases the invoice's holds that are no
 * longer valid, in a transaction of its own (they take step 4 and 5 locks of other codes, which
 * must not come before the new code's step 4). Reading the panel releases nothing. A credit hold
 * locks the grants it reserves after its discount row (step 5, in ascending grant ID).
 * <p>
 * <b>Market scope.</b> Every method works in the caller's market and needs one. Outside any
 * transaction: each method runs its own.
 */
@Service
public class CheckoutDiscountService {

	static final EnumSet<InvoiceDiscountStatus> ON_INVOICE = EnumSet.of(InvoiceDiscountStatus.HELD,
			InvoiceDiscountStatus.APPLIED);

	/** How often an apply is retried when a hold of the same code lapsed while it ran. */
	private static final int APPLY_ROUNDS = 3;

	private final InvoiceService invoices;

	private final CheckoutService checkout;

	private final AgreementService agreements;

	private final InvoiceDiscountRepository discounts;

	private final PromotionRepository promotions;

	private final PromotionCounters counters;

	private final DiscountChecks checks;

	private final DiscountReleases releases;

	private final PromotionRecords records;

	private final Timers timers;

	private final ServiceCreditGrantRepository grants;

	private final CreditReservations reservations;

	private final TransactionTemplate transactions;

	private final TransactionTemplate readOnly;

	CheckoutDiscountService(InvoiceService invoices, CheckoutService checkout, AgreementService agreements,
			InvoiceDiscountRepository discounts, PromotionRepository promotions, PromotionCounters counters,
			DiscountChecks checks, DiscountReleases releases, PromotionRecords records, Timers timers,
			ServiceCreditGrantRepository grants, CreditReservations reservations,
			PlatformTransactionManager transactionManager) {
		this.invoices = invoices;
		this.checkout = checkout;
		this.agreements = agreements;
		this.discounts = discounts;
		this.promotions = promotions;
		this.counters = counters;
		this.checks = checks;
		this.releases = releases;
		this.records = records;
		this.timers = timers;
		this.grants = grants;
		this.reservations = reservations;
		this.transactions = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * The outcome of applying a code or credit: the panel, and whether a hold was created (201) or not
	 * (200: the code was already held or applied, or the credit hold was recalculated).
	 */
	public record AppliedCode(InvoiceDiscountsView panel, boolean created) {

	}

	/**
	 * The invoice's discount panel: its APPLIED discounts and its HELD ones that are valid now, what
	 * it owes before and after them, and whether a code can be entered now. Releases nothing.
	 * @throws InvoiceNotFoundException if the market has no such invoice, it is a draft, or the
	 * customer does not pay it
	 */
	public InvoiceDiscountsView panel(UUID invoiceId, UUID customerId) {
		MarketScope.require();
		return Objects.requireNonNull(this.readOnly.execute(status -> panelOf(payersInvoice(invoiceId, customerId))));
	}

	/**
	 * Holds the code's discount on the invoice, or answers with the panel unchanged when the code is
	 * already held or applied on it.
	 * @param code as the customer typed it (matched in upper case)
	 * @throws PromotionInvalidInputException with one code at {@code /code}
	 * @throws PromotionCheckoutLockedException if the invoice cannot take a discount now
	 * @throws PromotionCodeAttemptsThrottledException after {@code codeAttemptsPerHour}
	 */
	public AppliedCode applyCode(UUID invoiceId, UUID customerId, String code) {
		MarketScope.require();
		String normalised = code.strip().toUpperCase(Locale.ROOT);
		this.readOnly.executeWithoutResult(status -> payersInvoice(invoiceId, customerId));
		Optional<PromotionsProperties.Market> market = this.checks.market();
		if (market.isEmpty()) {
			// OPEN-QUESTION (P1.Q0-C, Q9; https://github.com/zekariass/home-service/pull/98): a market
			// without promotions settings takes no codes; one answer for every code.
			throw PromotionInvalidInputException.code(PromotionInvalidInputException.CODE_NOT_FOUND);
		}
		countAttempt(customerId, market.get());
		for (int round = 1;; round++) {
			this.transactions.executeWithoutResult(status -> releaseInvalidHolds(invoiceId));
			try {
				return Objects.requireNonNull(this.transactions
					.execute(status -> hold(payersInvoice(invoiceId, customerId), customerId, normalised, market.get())));
			}
			catch (HoldLapsedMeanwhile lapsed) {
				if (round >= APPLY_ROUNDS) {
					throw new PromotionCheckoutLockedException("a hold of the code kept lapsing on invoice " + invoiceId);
				}
			}
		}
	}

	/**
	 * Holds service credit on the invoice: the lowest of the credit available, {@code maximum} when
	 * sent, and what the discountable lines still owe after the invoice's codes, never below
	 * {@code minimumAmountToPay} (STACKING AND AMOUNTS). One credit discount per invoice: a HELD one is
	 * replaced by the new calculation (released {@code REPLACED}); an APPLIED one cannot be.
	 * <p>
	 * OPEN-QUESTION (P1.Q0-C, Q3; https://github.com/zekariass/home-service/pull/98): the contract does
	 * not say how a request answers when the invoice's credit is already APPLIED (an attempt started
	 * and failed). Placeholder: 409 {@code promotion-state-conflict}, nothing changed.
	 * @param maximum the most the customer wants to use, if they said
	 * @throws PromotionInvalidInputException {@code invalid} at {@code /maximumAmount};
	 * {@code no_credit_available}, {@code nothing_to_discount} or {@code credit_not_with_code} at
	 * {@code /}
	 * @throws PromotionCheckoutLockedException if the invoice cannot take a discount now
	 * @throws PromotionStateConflictException if the invoice's credit is APPLIED
	 */
	public AppliedCode applyCredit(UUID invoiceId, UUID customerId, @Nullable Money maximum) {
		MarketScope.require();
		InvoiceView read = Objects.requireNonNull(this.readOnly.execute(status -> payersInvoice(invoiceId, customerId)));
		if (maximum != null && (!maximum.currency().equals(read.currency()) || !maximum.isPositive()
				|| !maximum.isAlignedTo(this.records.currency(read.currency())))) {
			throw new PromotionInvalidInputException("/maximumAmount", PromotionInvalidInputException.INVALID);
		}
		Optional<PromotionsProperties.Market> market = this.checks.market();
		if (market.isEmpty()) {
			// OPEN-QUESTION (P1.Q0-C, Q17; https://github.com/zekariass/home-service/pull/98): a market
			// without promotions settings takes no credit.
			throw PromotionInvalidInputException.credit(PromotionInvalidInputException.NO_CREDIT_AVAILABLE);
		}
		this.transactions.executeWithoutResult(status -> releaseInvalidHolds(invoiceId));
		return Objects.requireNonNull(this.transactions
			.execute(status -> holdCredit(payersInvoice(invoiceId, customerId), customerId, maximum, market.get())));
	}

	/**
	 * Releases a HELD discount of the invoice (HELD -remove-> RELEASED) and gives its use back.
	 * @throws InvoiceDiscountNotFoundException if the invoice has no such discount held or applied
	 * @throws PromotionStateConflictException if it is APPLIED
	 * @throws PromotionCheckoutLockedException if the invoice cannot lose a discount now
	 */
	public InvoiceDiscountsView remove(UUID invoiceId, UUID discountId, UUID customerId) {
		MarketScope.require();
		return Objects.requireNonNull(this.transactions.execute(status -> {
			InvoiceView invoice = payersInvoice(invoiceId, customerId);
			InvoiceDiscountEntity discount = this.discounts.findById(discountId)
				.filter(found -> found.getInvoiceId().equals(invoiceId))
				.filter(found -> ON_INVOICE.contains(found.getStatus()))
				.orElseThrow(() -> new InvoiceDiscountNotFoundException(discountId));
			if (discount.getStatus() == InvoiceDiscountStatus.APPLIED) {
				throw new PromotionStateConflictException("discount " + discountId + " is APPLIED");
			}
			// Step 3, then the plain-read checks.
			this.counters.lockCreditAccount(customerId, invoice.currency(), this.records.now());
			requireAcceptsChanges(invoice);
			List<DiscountReleases.Released> released = this.releases.release(List.of(discountId),
					DiscountReleaseReason.REMOVED, InvoiceDiscountLifecycle.Event.REMOVE, Actor.customer(customerId.toString()));
			if (released.isEmpty()) {
				InvoiceDiscountEntity now = this.discounts.findById(discountId).orElseThrow();
				if (now.getStatus() == InvoiceDiscountStatus.APPLIED) {
					throw new PromotionStateConflictException("discount " + discountId + " is APPLIED");
				}
				throw new InvoiceDiscountNotFoundException(discountId);
			}
			return panelOf(this.invoices.get(invoiceId));
		}));
	}

	// --- Applying ---

	private void countAttempt(UUID customerId, PromotionsProperties.Market market) {
		Instant now = this.records.now();
		Instant window = now.truncatedTo(ChronoUnit.HOURS);
		if (this.counters.countCodeAttempt(customerId, window) > market.codeAttemptsPerHour()) {
			throw new PromotionCodeAttemptsThrottledException(Duration.between(now, window.plus(1, ChronoUnit.HOURS)));
		}
	}

	/** Releases the invoice's holds that are no longer valid, in a transaction of its own. */
	private void releaseInvalidHolds(UUID invoiceId) {
		List<UUID> heldIds = this.discounts.findIdsByInvoiceIdAndStatus(invoiceId, InvoiceDiscountStatus.HELD);
		if (heldIds.isEmpty()) {
			return;
		}
		InvoiceView invoice = this.invoices.get(invoiceId);
		Instant now = this.records.now();
		this.counters.lockCreditAccount(invoice.payerCustomerId(), invoice.currency(), now);
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoiceId, ON_INVOICE);
		Map<UUID, PromotionEntity> byId = promotionsOf(onInvoice);
		List<InvoiceDiscountEntity> valid = validHolds(invoice, onInvoice, byId, now);
		Map<DiscountReleaseReason, List<UUID>> invalid = new HashMap<>();
		for (InvoiceDiscountEntity discount : onInvoice) {
			if (discount.getStatus() != InvoiceDiscountStatus.HELD || valid.contains(discount)) {
				continue;
			}
			UUID promotionId = discount.getPromotionId();
			PromotionEntity promotion = (promotionId == null) ? null : byId.get(promotionId);
			DiscountReleaseReason reason = !DiscountChecks.discountable(invoice) ? DiscountReleaseReason.INVOICE_CLOSED
					: !now.isBefore(discount.getHeldUntil()) ? DiscountReleaseReason.HOLD_EXPIRED
							: (discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
									? DiscountReleaseReason.CREDIT_UNAVAILABLE
									: (promotion == null || !DiscountChecks.usable(promotion, now))
											? DiscountReleaseReason.PROMOTION_NOT_ACTIVE : DiscountReleaseReason.REPLACED;
			invalid.computeIfAbsent(reason, key -> new ArrayList<>()).add(discount.id());
		}
		// One release per reason; each takes its locks in order and holds them to the end.
		invalid.entrySet()
			.stream()
			.sorted(Map.Entry.comparingByKey())
			.forEach(entry -> this.releases.release(entry.getValue(), entry.getKey(),
					(entry.getKey() == DiscountReleaseReason.HOLD_EXPIRED) ? InvoiceDiscountLifecycle.Event.EXPIRE
							: InvoiceDiscountLifecycle.Event.INVALIDATE,
					PromotionRecords.system()));
	}

	private AppliedCode hold(InvoiceView invoice, UUID customerId, String code, PromotionsProperties.Market market) {
		Instant now = this.records.now();
		// Step 3: the payer's credit account, then the plain-read checks.
		this.counters.lockCreditAccount(customerId, invoice.currency(), now);
		requireAcceptsChanges(invoice);
		DiscountRules.Settings settings = this.checks.settings(invoice)
			.orElseThrow(() -> PromotionInvalidInputException.code(PromotionInvalidInputException.CODE_NOT_FOUND));
		PromotionEntity promotion = this.promotions.findByCode(code)
			.filter(found -> DiscountChecks.usable(found, now))
			.filter(found -> found.getCurrency().equals(invoice.currency()))
			.orElseThrow(() -> PromotionInvalidInputException.code(PromotionInvalidInputException.CODE_NOT_FOUND));
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoice.id(),
				ON_INVOICE);
		Map<UUID, PromotionEntity> byId = promotionsOf(onInvoice);
		List<InvoiceDiscountEntity> valid = validHolds(invoice, onInvoice, byId, now);
		List<InvoiceDiscountEntity> current = onInvoice.stream()
			.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.APPLIED || valid.contains(discount))
			.toList();
		if (current.stream().anyMatch(discount -> promotion.id().equals(discount.getPromotionId()))) {
			return new AppliedCode(panelOf(invoice), false);
		}
		if (onInvoice.stream().anyMatch(discount -> promotion.id().equals(discount.getPromotionId()))) {
			// A hold of this code lapsed after the invalid holds were released: release it and retry.
			throw new HoldLapsedMeanwhile();
		}
		long codes = current.stream().filter(discount -> discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE).count();
		if (codes >= market.codesPerInvoice()) {
			throw PromotionInvalidInputException.code(PromotionInvalidInputException.CODE_LIMIT_PER_INVOICE);
		}
		if (businessInvoice(invoice)) {
			// PR #101: an invoice of a business account takes no discount (Q4, Q14).
			throw PromotionInvalidInputException.code(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		}
		if (Boolean.TRUE.equals(promotion.getEligibilityFirstBooking()) && this.checks.hasPaidBooking(customerId)) {
			throw PromotionInvalidInputException.code(PromotionInvalidInputException.FIRST_BOOKING_ONLY);
		}
		List<String> serviceCodes = PromotionCodec.strings(promotion.getEligibilityServiceCodes());
		if (!serviceCodes.isEmpty() && this.agreements.agreedService(invoice.agreementId())
			.map(AgreedServiceView::serviceCode)
			.filter(serviceCodes::contains)
			.isEmpty()) {
			throw PromotionInvalidInputException.code(PromotionInvalidInputException.SERVICE_NOT_ELIGIBLE);
		}
		// Credit applies after the code: a HELD credit discount is not before it (it is recalculated below).
		List<DiscountRules.OtherDiscount> others = othersOf(current.stream()
			.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.APPLIED
					|| discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE)
			.toList());
		DiscountRules.Outcome outcome = DiscountRules.calculate(invoice, DiscountChecks.terms(promotion), others, settings);
		if (outcome instanceof DiscountRules.Refused refused) {
			throw PromotionInvalidInputException.code(refused.code());
		}
		DiscountRules.Discount calculated = (DiscountRules.Discount) outcome;
		// Step 4: the code's counter, then the customer's, each one conditional UPDATE (USAGE LIMITS).
		if (!this.counters.holdUse(promotion.id(), now)) {
			throw PromotionInvalidInputException.code(this.counters.usageLimitReached(promotion.id())
					? PromotionInvalidInputException.USAGE_LIMIT_REACHED : PromotionInvalidInputException.CODE_NOT_FOUND);
		}
		if (!this.counters.holdCustomerUse(promotion.id(), customerId,
				Objects.requireNonNull(promotion.getUsageLimitPerCustomer(), "usageLimitPerCustomer"), now)) {
			throw PromotionInvalidInputException.code(PromotionInvalidInputException.CUSTOMER_LIMIT_REACHED);
		}
		// Step 5: the new discount, its split and its hold timer.
		InvoiceDiscountEntity discount = this.discounts.saveAndFlush(new InvoiceDiscountEntity(invoice.id(), customerId,
				promotion.id(), calculated.amount(), settings.currency(), calculated.cappedBy(),
				now.plus(market.discountHold())));
		this.counters.insertLines(discount.id(), invoice.currency(), calculated.shares(), now);
		this.timers.schedule(DiscountHoldExpiry.timer(discount));
		// The invoice's credit hold, recalculated after the new code (its own steps 5 and 7).
		Optional<InvoiceDiscountEntity> credit = current.stream()
			.filter(held -> held.getKind() == InvoiceDiscountKind.SERVICE_CREDIT
					&& held.getStatus() == InvoiceDiscountStatus.HELD)
			.findFirst();
		if (credit.isPresent()) {
			recalculateCredit(invoice, customerId, credit.get(), market);
		}
		// Step 7.
		this.records.recordCreated(InvoiceDiscountLifecycle.RECORD_TYPE, discount.id(), InvoiceDiscountStatus.HELD,
				InvoiceDiscountLifecycle.HELD_EVENT, Actor.customer(customerId.toString()), PromotionRecords.CUSTOMER_SOURCE);
		return new AppliedCode(panelOf(invoice), true);
	}

	/**
	 * Replaces the invoice's credit hold after a code was held: released {@code REPLACED}, then held
	 * again with the same {@code maximumAmount} on what the codes now leave, unless nothing is left
	 * for it (or credit no longer combines with a code), in which case it stays released.
	 */
	private void recalculateCredit(InvoiceView invoice, UUID customerId, InvoiceDiscountEntity credit,
			PromotionsProperties.Market market) {
		Money maximum = credit.getRequestedMaximum();
		this.releases.release(List.of(credit.id()), DiscountReleaseReason.REPLACED, InvoiceDiscountLifecycle.Event.INVALIDATE,
				PromotionRecords.system());
		try {
			placeCredit(invoice, customerId, maximum, market);
		}
		catch (PromotionInvalidInputException nothingLeft) {
			// Refused before anything was written: the credit stays released.
		}
	}

	private AppliedCode holdCredit(InvoiceView invoice, UUID customerId, @Nullable Money maximum,
			PromotionsProperties.Market market) {
		// Step 3: the payer's credit account, then the plain-read checks.
		this.counters.lockCreditAccount(customerId, invoice.currency(), this.records.now());
		requireAcceptsChanges(invoice);
		if (businessInvoice(invoice)) {
			// PR #101: an invoice of a business account takes no discount (Q4, Q14).
			throw PromotionInvalidInputException.credit(PromotionInvalidInputException.NOTHING_TO_DISCOUNT);
		}
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoice.id(),
				ON_INVOICE);
		if (onInvoice.stream()
			.anyMatch(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT
					&& discount.getStatus() == InvoiceDiscountStatus.APPLIED)) {
			throw new PromotionStateConflictException("the service credit of invoice " + invoice.id() + " is APPLIED");
		}
		Optional<InvoiceDiscountEntity> previous = onInvoice.stream()
			.filter(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
			.findFirst();
		if (previous.isPresent()) {
			// Replaced by the new calculation; a refusal below rolls the release back.
			this.releases.release(List.of(previous.get().id()), DiscountReleaseReason.REPLACED,
					InvoiceDiscountLifecycle.Event.INVALIDATE, PromotionRecords.system());
		}
		placeCredit(invoice, customerId, maximum, market);
		return new AppliedCode(panelOf(invoice), previous.isEmpty());
	}

	/**
	 * Holds credit on the invoice after its codes: the calculation, then the new discount, its split,
	 * its reservations of the grants (soonest expiry first, each grant locked in ascending ID after
	 * the discount, step 5), its hold timer and its history (step 7). The caller holds the payer's
	 * credit account and has released the invoice's previous credit hold.
	 * @throws PromotionInvalidInputException at {@code /}, before anything is written
	 */
	private void placeCredit(InvoiceView invoice, UUID customerId, @Nullable Money maximum,
			PromotionsProperties.Market market) {
		Instant now = this.records.now();
		DiscountRules.Settings settings = this.checks.settings(invoice)
			.orElseThrow(() -> PromotionInvalidInputException.credit(PromotionInvalidInputException.NO_CREDIT_AVAILABLE));
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoice.id(),
				ON_INVOICE);
		Map<UUID, PromotionEntity> byId = promotionsOf(onInvoice);
		List<InvoiceDiscountEntity> valid = validHolds(invoice, onInvoice, byId, now);
		List<InvoiceDiscountEntity> before = onInvoice.stream()
			.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.APPLIED || valid.contains(discount))
			.toList();
		if (!market.creditWithCode()
				&& before.stream().anyMatch(discount -> discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE)) {
			throw PromotionInvalidInputException.credit(PromotionInvalidInputException.CREDIT_NOT_WITH_CODE);
		}
		List<ServiceCreditGrantEntity> spendable = this.grants.findSpendable(customerId, invoice.currency(), now);
		Money available = spendable.stream()
			.map(ServiceCreditGrantEntity::available)
			.reduce(Money.zero(invoice.currency()), Money::plus);
		DiscountRules.Outcome outcome = DiscountRules.calculateCredit(invoice, othersOf(before), settings, available,
				maximum);
		if (outcome instanceof DiscountRules.Refused refused) {
			throw PromotionInvalidInputException.credit(refused.code());
		}
		DiscountRules.Discount calculated = (DiscountRules.Discount) outcome;
		List<GrantShare> shares = soonestFirst(spendable, calculated.amount());
		// Step 5: the new discount, its split, its reservations and its hold timer.
		InvoiceDiscountEntity discount = this.discounts.saveAndFlush(InvoiceDiscountEntity.credit(invoice.id(),
				customerId, calculated.amount(), settings.currency(), calculated.cappedBy(),
				now.plus(market.discountHold()), maximum));
		this.counters.insertLines(discount.id(), invoice.currency(), calculated.shares(), now);
		this.reservations.reserve(discount, shares, now);
		this.timers.schedule(DiscountHoldExpiry.timer(discount));
		this.discounts.flush();
		// Step 7.
		this.records.recordCreated(InvoiceDiscountLifecycle.RECORD_TYPE, discount.id(), InvoiceDiscountStatus.HELD,
				InvoiceDiscountLifecycle.HELD_EVENT, Actor.customer(customerId.toString()), PromotionRecords.CUSTOMER_SOURCE);
	}

	/**
	 * The parts of the grants that make up the amount: soonest expiry first, then the oldest grant
	 * (the order {@code findSpendable} returns), each at most what it has not held (Q17).
	 */
	static List<GrantShare> soonestFirst(List<ServiceCreditGrantEntity> spendable, Money amount) {
		List<GrantShare> shares = new ArrayList<>();
		Money rest = amount;
		for (ServiceCreditGrantEntity grant : spendable) {
			if (!rest.isPositive()) {
				break;
			}
			Money available = grant.available();
			if (!available.isPositive()) {
				continue;
			}
			Money part = available.isLessThan(rest) ? available : rest;
			shares.add(new GrantShare(grant.id(), part.amount()));
			rest = rest.minus(part);
		}
		if (rest.isPositive()) {
			throw new IllegalStateException("The spendable grants do not cover the credit calculated");
		}
		return shares;
	}

	/** The discounts as the calculation's others, in ID order, with their line shares. */
	private List<DiscountRules.OtherDiscount> othersOf(List<InvoiceDiscountEntity> before) {
		Map<UUID, List<LineShare>> lines = this.counters.linesOf(before.stream().map(InvoiceDiscountEntity::id).toList());
		return before.stream()
			.sorted(Comparator.comparing(InvoiceDiscountEntity::id))
			.map(discount -> new DiscountRules.OtherDiscount(discount.getAmount(),
					discount.getStatus() == InvoiceDiscountStatus.APPLIED, lines.getOrDefault(discount.id(), List.of())))
			.toList();
	}

	/** A hold of the code being applied lapsed between the release and the hold: retried. */
	private static final class HoldLapsedMeanwhile extends RuntimeException {

		HoldLapsedMeanwhile() {
			super("A hold of the code lapsed meanwhile", null, false, false);
		}

	}

	// --- The panel ---

	private InvoiceDiscountsView panelOf(InvoiceView invoice) {
		Instant now = this.records.now();
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoice.id(),
				ON_INVOICE);
		Map<UUID, PromotionEntity> byId = promotionsOf(onInvoice);
		List<InvoiceDiscountEntity> valid = validHolds(invoice, onInvoice, byId, now);
		List<InvoiceDiscountEntity> shown = onInvoice.stream()
			.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.APPLIED || valid.contains(discount))
			.sorted(Comparator.comparing(InvoiceDiscountEntity::id))
			.toList();
		Money held = DiscountChecks.total(invoice, valid);
		Optional<PromotionsProperties.Market> takesChanges = this.checks.market()
			.filter(market -> DiscountChecks.discountable(invoice))
			.filter(market -> !businessInvoice(invoice))
			.filter(market -> this.checkout.acceptsDiscountChanges(invoice.id()));
		boolean canApplyCode = takesChanges
			.filter(market -> shown.stream().filter(discount -> discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE)
				.count() < market.codesPerInvoice())
			.isPresent();
		Money creditAvailable = this.grants.findSpendable(invoice.payerCustomerId(), invoice.currency(), now)
			.stream()
			.map(ServiceCreditGrantEntity::available)
			.reduce(Money.zero(invoice.currency()), Money::plus);
		boolean creditHeld = shown.stream()
			.anyMatch(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT
					&& discount.getStatus() == InvoiceDiscountStatus.HELD);
		boolean canUseCredit = takesChanges
			.filter(market -> creditAvailable.isPositive() || creditHeld)
			.filter(market -> shown.stream()
				.noneMatch(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT
						&& discount.getStatus() == InvoiceDiscountStatus.APPLIED))
			.filter(market -> market.creditWithCode()
					|| shown.stream().noneMatch(discount -> discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE))
			.isPresent();
		Map<UUID, List<GrantShare>> reserved = this.counters.grantsOf(shown.stream()
			.filter(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
			.map(InvoiceDiscountEntity::id)
			.toList());
		return new InvoiceDiscountsView(invoice.id(), invoice.balance(), held, invoice.balance().minus(held),
				shown.stream()
					.map(discount -> PromotionViews.discount(discount, byId,
							reserved.getOrDefault(discount.id(), List.of()).stream().map(GrantShare::grantId).toList()))
					.toList(),
				creditAvailable.isPositive() ? creditAvailable : null, canApplyCode, canUseCredit);
	}

	// --- Helpers ---

	/** The invoice, if the customer pays it and it is not a draft (as billing's checkout). */
	private InvoiceView payersInvoice(UUID invoiceId, UUID customerId) {
		InvoiceView invoice = this.invoices.get(invoiceId);
		if (invoice.status() == InvoiceStatus.DRAFT || !invoice.payerCustomerId().equals(customerId)) {
			throw new InvoiceNotFoundException(invoiceId);
		}
		return invoice;
	}

	private void requireAcceptsChanges(InvoiceView invoice) {
		if (!DiscountChecks.discountable(invoice)) {
			throw new PromotionCheckoutLockedException("invoice " + invoice.id() + " is " + invoice.status()
					+ (invoice.paid().isPositive() ? " with a payment" : ""));
		}
		if (!this.checkout.acceptsDiscountChanges(invoice.id())) {
			throw new PromotionCheckoutLockedException("invoice " + invoice.id() + " has a payment under way");
		}
	}

	private boolean businessInvoice(InvoiceView invoice) {
		return this.agreements.get(invoice.agreementId()).businessAccountId() != null;
	}

	private List<InvoiceDiscountEntity> validHolds(InvoiceView invoice, List<InvoiceDiscountEntity> onInvoice,
			Map<UUID, PromotionEntity> byId, Instant now) {
		return this.checks.validHolds(invoice, onInvoice, byId::get, now);
	}

	private Map<UUID, PromotionEntity> promotionsOf(List<InvoiceDiscountEntity> onInvoice) {
		Map<UUID, PromotionEntity> byId = new HashMap<>();
		List<UUID> ids = onInvoice.stream()
			.map(InvoiceDiscountEntity::getPromotionId)
			.filter(Objects::nonNull)
			.map(Objects::requireNonNull)
			.distinct()
			.toList();
		this.promotions.findAllById(ids).forEach(promotion -> byId.put(promotion.id(), promotion));
		return byId;
	}

}
