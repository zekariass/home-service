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
import com.homeservice.api.promotions.persistence.PromotionCounters.LineShare;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.PromotionRepository;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.Timers;

/**
 * The checkout's discount panel for the invoice's payer (promotions.yaml listMyInvoiceDiscounts,
 * applyMyPromotionCode, removeMyInvoiceDiscount; WHERE A DISCOUNT APPEARS, USAGE LIMITS).
 * <p>
 * <b>Locks.</b> Applying and removing start at LOCK ORDER step 3 (the payer's credit account) and
 * never take a billing lock: whether an attempt of the invoice is under way is a plain read through
 * billing's published API, a best-effort check, as the contract describes. A use of a code is held
 * by one conditional UPDATE of its counter and then of the customer's (step 4), so no ordering of
 * concurrent checkouts exceeds a limit. Applying first releases the invoice's holds that are no
 * longer valid, in a transaction of its own (they take step 4 and 5 locks of other codes, which
 * must not come before the new code's step 4). Reading the panel releases nothing.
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

	private final TransactionTemplate transactions;

	private final TransactionTemplate readOnly;

	CheckoutDiscountService(InvoiceService invoices, CheckoutService checkout, AgreementService agreements,
			InvoiceDiscountRepository discounts, PromotionRepository promotions, PromotionCounters counters,
			DiscountChecks checks, DiscountReleases releases, PromotionRecords records, Timers timers,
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
		this.transactions = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/** The outcome of applying a code: the panel, and whether a hold was created (201) or not (200). */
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
		Map<UUID, List<LineShare>> lines = this.counters.linesOf(current.stream().map(InvoiceDiscountEntity::id).toList());
		List<DiscountRules.OtherDiscount> others = current.stream()
			.sorted(Comparator.comparing(InvoiceDiscountEntity::id))
			.map(discount -> new DiscountRules.OtherDiscount(discount.getAmount(),
					discount.getStatus() == InvoiceDiscountStatus.APPLIED, lines.getOrDefault(discount.id(), List.of())))
			.toList();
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
		// Step 7.
		this.records.recordCreated(InvoiceDiscountLifecycle.RECORD_TYPE, discount.id(), InvoiceDiscountStatus.HELD,
				InvoiceDiscountLifecycle.HELD_EVENT, Actor.customer(customerId.toString()), PromotionRecords.CUSTOMER_SOURCE);
		return new AppliedCode(panelOf(invoice), true);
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
		boolean canApplyCode = this.checks.market()
			.filter(market -> DiscountChecks.discountable(invoice))
			.filter(market -> shown.stream().filter(discount -> discount.getKind() == InvoiceDiscountKind.PROMOTION_CODE)
				.count() < market.codesPerInvoice())
			.filter(market -> !businessInvoice(invoice))
			.filter(market -> this.checkout.acceptsDiscountChanges(invoice.id()))
			.isPresent();
		return new InvoiceDiscountsView(invoice.id(), invoice.balance(), held, invoice.balance().minus(held),
				shown.stream().map(discount -> PromotionViews.discount(discount, byId)).toList(), null, canApplyCode,
				false);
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
		return this.checks.validHolds(invoice, onInvoice, byId::get,
				this.counters.linesOf(onInvoice.stream().map(InvoiceDiscountEntity::id).toList()), now);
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
