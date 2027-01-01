package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.billing.CheckoutDiscountSource;
import com.homeservice.api.billing.CreditNoteReason;
import com.homeservice.api.billing.CreditNoteView;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionEntity;
import com.homeservice.api.promotions.persistence.PromotionRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * The promotions module's discounts at billing's checkout (billing's {@link CheckoutDiscountSource};
 * promotions.yaml ATTEMPT START ORDER). {@link #heldDiscounts} is a plain read; {@link #commitHeld}
 * runs inside billing's attempt start, after billing's checkout and intent locks (LOCK ORDER steps
 * 1 and 2): it locks the payer's credit account (3), the code and customer counters in ascending
 * promotion ID (4), the invoice's held discounts in ascending ID and then the grants its credit
 * discount reserves, in ascending ID (5), each read again after its lock; re-checks them; and only
 * then has billing issue one credit note per discount (6: PROMOTION_CODE for a code,
 * SERVICE_CREDIT for credit, whose reserved parts are then spent), recording the history and
 * events last (7). It never cancels a hold's timer (USAGE LIMITS):
 * the timer fires later and finds the discount no longer HELD.
 */
@Component
class PromotionDiscountSource implements CheckoutDiscountSource {

	private static final EnumSet<InvoiceDiscountStatus> ON_INVOICE = EnumSet.of(InvoiceDiscountStatus.HELD,
			InvoiceDiscountStatus.APPLIED);

	private final InvoiceDiscountRepository discounts;

	private final PromotionRepository promotions;

	private final PromotionCounters counters;

	private final DiscountChecks checks;

	private final PromotionRecords records;

	private final CreditReservations reservations;

	private final EntityManager entityManager;

	PromotionDiscountSource(InvoiceDiscountRepository discounts, PromotionRepository promotions,
			PromotionCounters counters, DiscountChecks checks, PromotionRecords records,
			CreditReservations reservations, EntityManager entityManager) {
		this.discounts = discounts;
		this.promotions = promotions;
		this.counters = counters;
		this.checks = checks;
		this.records = records;
		this.reservations = reservations;
		this.entityManager = entityManager;
	}

	@Override
	@Transactional(readOnly = true)
	public HeldDiscounts heldDiscounts(InvoiceView invoice) {
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoice.id(),
				ON_INVOICE);
		if (onInvoice.stream().noneMatch(discount -> discount.getStatus() == InvoiceDiscountStatus.HELD)) {
			return HeldDiscounts.none(invoice.currency());
		}
		List<InvoiceDiscountEntity> valid = validHolds(invoice, onInvoice, promotionsOf(onInvoice));
		return new HeldDiscounts(valid.stream().map(InvoiceDiscountEntity::id).toList(),
				DiscountChecks.total(invoice, valid));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public List<AppliedDiscount> commitHeld(InvoiceView invoice, HeldDiscounts counted, CreditNoteIssuer issuer) {
		Instant now = this.records.now();
		UUID payer = invoice.payerCustomerId();
		// Step 3: the payer's credit account.
		this.counters.lockCreditAccount(payer, invoice.currency(), now);
		TreeSet<UUID> ids = new TreeSet<>(
				this.discounts.findIdsByInvoiceIdAndStatus(invoice.id(), InvoiceDiscountStatus.HELD));
		ids.addAll(counted.discountIds());
		List<InvoiceDiscountEntity> read = this.discounts.findAllById(ids);
		if (read.size() != ids.size()) {
			throw new HeldDiscountsChangedException("a counted discount of invoice " + invoice.id() + " is unknown");
		}
		// Step 4: the codes' counters and rows, in ascending promotion ID, read again after the lock.
		Map<UUID, PromotionEntity> byId = new HashMap<>();
		read.stream()
			.map(InvoiceDiscountEntity::getPromotionId)
			.filter(Objects::nonNull)
			.map(Objects::requireNonNull)
			.distinct()
			.sorted()
			.forEach(promotionId -> {
				this.counters.lockUses(promotionId, payer);
				this.promotions.findById(promotionId).ifPresent(promotion -> {
					this.entityManager.refresh(promotion);
					byId.put(promotionId, promotion);
				});
			});
		// Step 5: the discounts, in ascending ID, locked and read again (PromotionRecords.lockFresh:
		// the copies read above are in the persistence context and may be stale).
		List<UUID> credits = new ArrayList<>();
		for (UUID id : ids) {
			InvoiceDiscountEntity discount = PromotionRecords.lockFresh(this.entityManager, InvoiceDiscountEntity.class, id);
			if (discount != null && discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT) {
				credits.add(id);
			}
		}
		// Step 5, continued: the grants the credit discounts reserve, in ascending ID.
		this.reservations.lockGrants(credits);
		List<InvoiceDiscountEntity> onInvoice = this.discounts.findByInvoiceIdAndStatusInOrderByIdAsc(invoice.id(),
				ON_INVOICE);
		List<InvoiceDiscountEntity> valid = validHolds(invoice, onInvoice, byId);
		List<UUID> validIds = valid.stream().map(InvoiceDiscountEntity::id).sorted().toList();
		Money total = DiscountChecks.total(invoice, valid);
		if (!validIds.equals(counted.discountIds()) || !total.equals(counted.total())) {
			// Nothing written yet: billing refuses the start and the transaction rolls back. The
			// invalid holds are released later, outside the refused start.
			throw new HeldDiscountsChangedException(
					"the valid held discounts of invoice " + invoice.id() + " are " + validIds);
		}
		// Step 6: one credit note per discount, through billing.
		Actor actor = PromotionRecords.system();
		List<Committed> committed = new ArrayList<>();
		for (InvoiceDiscountEntity discount : valid) {
			committed.add(commitOne(discount, actor, new InvoiceDiscountLifecycle.Context(false), issuer, now));
		}
		this.discounts.flush();
		return recordHistory(invoice.id(), committed);
	}

	/**
	 * One discount's commit: the table's row (a rejection is a 409), then its side effect, the
	 * credit note through billing (and, for credit, its reserved parts spent). The caller has taken
	 * steps 3 to 5 and records the history after the flush ({@link #recordHistory}).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Committed commitOne(InvoiceDiscountEntity discount, Actor actor, InvoiceDiscountLifecycle.Context context,
			CreditNoteIssuer issuer, Instant now) {
		TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result = PromotionRecords.apply(
				InvoiceDiscountLifecycle.TABLE, discount.getStatus(), InvoiceDiscountLifecycle.Event.COMMIT, actor, context);
		if (!result.sideEffects().contains(InvoiceDiscountLifecycle.ISSUE_CREDIT_NOTE)) {
			throw new IllegalStateException("A commit without its credit note");
		}
		boolean credit = discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT;
		CreditNoteView note = issuer.issue(credit ? CreditNoteReason.SERVICE_CREDIT : CreditNoteReason.PROMOTION_CODE,
				discount.getAmount());
		discount.recordApplied(result.to(), note.id(), note.number(), now);
		List<CreditReservations.UsedUp> usedUp = credit ? this.reservations.spend(discount) : List.of();
		return new Committed(discount, note, result, usedUp);
	}

	/** Step 7: the history and the events of the committed discounts. */
	@Transactional(propagation = Propagation.MANDATORY)
	List<AppliedDiscount> recordHistory(UUID invoiceId, List<Committed> committed) {
		UUID marketId = MarketScope.require();
		List<AppliedDiscount> applied = new ArrayList<>();
		for (Committed one : committed) {
			this.records.recordTransition(InvoiceDiscountLifecycle.RECORD_TYPE, one.discount().id(), one.result(),
					PromotionRecords.BILLING_SOURCE, null);
			this.records.publish(
					new InvoiceDiscountApplied(UuidV7.next(), marketId, one.discount().id(), invoiceId, one.note().id()));
			this.reservations.recordUsedUp(one.usedUp());
			applied.add(new AppliedDiscount(one.discount().id(), one.note().id()));
		}
		return applied;
	}

	private List<InvoiceDiscountEntity> validHolds(InvoiceView invoice, List<InvoiceDiscountEntity> onInvoice,
			Map<UUID, PromotionEntity> promotions) {
		return this.checks.validHolds(invoice, onInvoice, promotions::get, this.records.now());
	}

	private Map<UUID, PromotionEntity> promotionsOf(List<InvoiceDiscountEntity> onInvoice) {
		Map<UUID, PromotionEntity> byId = new HashMap<>();
		this.promotions
			.findAllById(onInvoice.stream().map(InvoiceDiscountEntity::getPromotionId).filter(Objects::nonNull).map(Objects::requireNonNull).distinct().toList())
			.forEach(promotion -> byId.put(promotion.id(), promotion));
		return byId;
	}

	record Committed(InvoiceDiscountEntity discount, CreditNoteView note,
			TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result,
			List<CreditReservations.UsedUp> usedUp) {

		Committed {
			usedUp = List.copyOf(usedUp);
		}

	}

}
