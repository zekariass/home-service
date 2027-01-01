package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.InvoiceDiscountRepository;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionCounters.GrantShare;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantRepository;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Gives back what the applied discounts of a voided invoice took (promotions.yaml Q12, decided with
 * D13 as docs/DECISION_REGISTER.md recommends). Billing voids an issued invoice only by a credit
 * note before anything was paid on it (its CANCEL_BY_CREDIT), so nothing was ever paid with these
 * discounts: each goes APPLIED -restore-> RESTORED, a code's use is given back to its counters, and
 * a credit discount's credit comes back as credit: one new RESTORED grant per grant it spent, with
 * that grant's original expiry (nothing for a grant whose expiry has passed, or that staff revoked).
 * Each new grant is keyed by (discount, grant), so a redelivered event restores once.
 * <p>
 * <b>Locks.</b> The caller holds the payer's credit account (LOCK ORDER step 3) and the codes'
 * counters (step 4); this takes them again (a no-op in the same transaction), the discounts in ascending ID and the grants they spent in ascending ID
 * (step 5), and records the history last (step 7). The new grants are new rows.
 */
@Component
class DiscountRestores {

	private final InvoiceDiscountRepository discounts;

	private final PromotionCounters counters;

	private final CreditReservations reservations;

	private final ServiceCreditGrantRepository grantRepository;

	private final ServiceCreditGrants grants;

	private final PromotionRecords records;

	private final EntityManager entityManager;

	DiscountRestores(InvoiceDiscountRepository discounts, PromotionCounters counters, CreditReservations reservations,
			ServiceCreditGrantRepository grantRepository, ServiceCreditGrants grants, PromotionRecords records,
			EntityManager entityManager) {
		this.discounts = discounts;
		this.counters = counters;
		this.reservations = reservations;
		this.grantRepository = grantRepository;
		this.grants = grants;
		this.records = records;
		this.entityManager = entityManager;
	}

	/** Restores the invoice's APPLIED discounts; the caller has checked that billing voided it. */
	@Transactional(propagation = Propagation.MANDATORY)
	void restoreVoided(UUID invoiceId) {
		TreeSet<UUID> ids = new TreeSet<>(
				this.discounts.findIdsByInvoiceIdAndStatus(invoiceId, InvoiceDiscountStatus.APPLIED));
		if (ids.isEmpty()) {
			return;
		}
		// Step 4: the counters of the codes, in ascending promotion ID.
		this.discounts.findAllById(ids)
			.stream()
			.filter(discount -> discount.getPromotionId() != null)
			.sorted(Comparator.comparing((InvoiceDiscountEntity discount) -> discount.getPromotionId()))
			.forEach(discount -> this.counters.lockUses(Objects.requireNonNull(discount.getPromotionId()),
					discount.getPayerCustomerId()));
		// Step 5: the discounts in ascending ID, read again after the lock, then the grants they spent.
		List<InvoiceDiscountEntity> locked = new ArrayList<>();
		for (UUID id : ids) {
			InvoiceDiscountEntity discount = PromotionRecords.lockFresh(this.entityManager, InvoiceDiscountEntity.class,
					id);
			if (discount != null && discount.getStatus() == InvoiceDiscountStatus.APPLIED) {
				locked.add(discount);
			}
		}
		this.reservations.lockGrants(locked.stream()
			.filter(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
			.map(InvoiceDiscountEntity::id)
			.toList());
		Actor system = PromotionRecords.system();
		Instant now = this.records.now();
		List<Restored> restored = new ArrayList<>();
		for (InvoiceDiscountEntity discount : locked) {
			restored.add(new Restored(discount, restoreOne(discount, system, now)));
		}
		this.discounts.flush();
		// Step 7.
		for (Restored one : restored) {
			this.records.recordTransition(InvoiceDiscountLifecycle.RECORD_TYPE, one.discount().id(), one.result(),
					PromotionRecords.sourceOf(system), null);
		}
	}

	private record Restored(InvoiceDiscountEntity discount,
			TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result) {
	}

	/**
	 * One discount's restore: the table's row (a rejection is a 409), the status, and its side
	 * effect. The caller has locked the counters, the discount and its grants, and records the
	 * history after the flush.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> restoreOne(InvoiceDiscountEntity discount,
			Actor actor, Instant now) {
		TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result = PromotionRecords.apply(
				InvoiceDiscountLifecycle.TABLE, discount.getStatus(), InvoiceDiscountLifecycle.Event.RESTORE, actor,
				new InvoiceDiscountLifecycle.Context(false));
		discount.recordRestored(result.to());
		if (result.sideEffects().contains(InvoiceDiscountLifecycle.GIVE_BACK_USE)) {
			UUID promotionId = discount.getPromotionId();
			if (promotionId != null) {
				this.counters.giveBackUse(promotionId, discount.getPayerCustomerId());
			}
			else {
				restoreCredit(discount, now);
			}
		}
		return result;
	}

	/**
	 * One RESTORED grant per grant the discount spent, with that grant's share, unless that grant has
	 * expired or was revoked.
	 * <p>
	 * OPEN-QUESTION (Q12; https://github.com/zekariass/home-service/pull/113): Q12 does not say
	 * whether credit spent from a grant that staff later revoked (for example for abuse) comes back.
	 * Until the owner decides, it does not: a revocation is never undone by a void (fail closed).
	 */
	private void restoreCredit(InvoiceDiscountEntity discount, Instant now) {
		String currencyCode = discount.getAmount().currency();
		CurrencyDefinition currency = this.records.currency(currencyCode);
		for (GrantShare share : this.counters.grantsOf(List.of(discount.id())).getOrDefault(discount.id(), List.of())) {
			ServiceCreditGrantEntity original = this.grantRepository.findById(share.grantId()).orElseThrow();
			Instant expiresAt = original.getExpiresAt();
			String key = "restore:" + discount.id() + ":" + original.id();
			if (expiresAt == null || !now.isBefore(expiresAt)
					|| original.getStatus() == ServiceCreditGrantStatus.REVOKED
					|| this.grantRepository.findBySourceAndIdempotencyKey(ServiceCreditSource.RESTORED, key).isPresent()) {
				continue;
			}
			this.grants.create(ServiceCreditGrantEntity.restored(original, Money.of(share.amount(), currencyCode),
					currency, discount.id(), key, now), PromotionRecords.system(), PromotionRecords.SYSTEM_SOURCE);
		}
	}

}
