package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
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
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Releases held discounts (HELD -> RELEASED) and gives their uses, or the credit they reserve,
 * back in the same transaction (promotions.yaml USAGE LIMITS). The caller has locked the payer's
 * credit account (LOCK ORDER step 3); this takes the code and customer counters in ascending
 * promotion ID (step 4), then the discount rows in ascending ID, each read again after its lock,
 * then the grants the credit discounts reserve, in ascending ID (step 5), and records the history
 * last (step 7). A discount no longer HELD when it is locked is left alone. The hold's timer is
 * never cancelled: it fires later and finds nothing to do.
 */
@Component
class DiscountReleases {

	private final InvoiceDiscountRepository discounts;

	private final PromotionCounters counters;

	private final PromotionRecords records;

	private final CreditReservations reservations;

	private final EntityManager entityManager;

	DiscountReleases(InvoiceDiscountRepository discounts, PromotionCounters counters, PromotionRecords records,
			CreditReservations reservations, EntityManager entityManager) {
		this.discounts = discounts;
		this.counters = counters;
		this.records = records;
		this.reservations = reservations;
		this.entityManager = entityManager;
	}

	/** A released discount and its transition. */
	record Released(InvoiceDiscountEntity discount, TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result) {

	}

	/**
	 * Releases those of the discounts that are still HELD.
	 * @return the ones released
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	List<Released> release(Collection<UUID> discountIds, DiscountReleaseReason reason,
			InvoiceDiscountLifecycle.Event event, Actor actor) {
		TreeSet<UUID> ids = new TreeSet<>(discountIds);
		if (ids.isEmpty()) {
			return List.of();
		}
		List<InvoiceDiscountEntity> read = this.discounts.findAllById(ids);
		// Step 4: the counters of the codes they hold, in ascending promotion ID.
		read.stream()
			.filter(discount -> discount.getStatus() == InvoiceDiscountStatus.HELD && discount.getPromotionId() != null)
			.map(discount -> new Uses(Objects.requireNonNull(discount.getPromotionId()), discount.getPayerCustomerId()))
			.distinct()
			.sorted(Comparator.comparing(Uses::promotionId).thenComparing(Uses::customerId))
			.forEach(uses -> this.counters.lockUses(uses.promotionId(), uses.customerId()));
		// Step 5: the discounts, in ascending ID, read again after the lock.
		Instant now = this.records.now();
		List<InvoiceDiscountEntity> locked = new ArrayList<>();
		for (UUID id : ids) {
			InvoiceDiscountEntity discount = PromotionRecords.lockFresh(this.entityManager, InvoiceDiscountEntity.class,
					id);
			if (discount != null && discount.getStatus() == InvoiceDiscountStatus.HELD) {
				locked.add(discount);
			}
		}
		// Step 5, continued: the grants the credit discounts reserve, in ascending ID.
		this.reservations.lockGrants(locked.stream()
			.filter(discount -> discount.getKind() == InvoiceDiscountKind.SERVICE_CREDIT)
			.map(InvoiceDiscountEntity::id)
			.toList());
		List<Released> released = new ArrayList<>();
		for (InvoiceDiscountEntity discount : locked) {
			TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result = releaseOne(discount,
					reason, event, actor, new InvoiceDiscountLifecycle.Context(!now.isBefore(discount.getHeldUntil())), now);
			released.add(new Released(discount, result));
		}
		this.discounts.flush();
		recordHistory(released, reason, actor);
		return released;
	}

	/**
	 * One discount's release: the table's row (a rejection is a 409), the release, and its side
	 * effect, the use given back to the code or the credit given back to the grants. The caller has
	 * locked the use counters (step 4), the discount and its grants (step 5), and records the history
	 * after the flush ({@link #recordHistory}).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> releaseOne(InvoiceDiscountEntity discount,
			DiscountReleaseReason reason, InvoiceDiscountLifecycle.Event event, Actor actor,
			InvoiceDiscountLifecycle.Context context, Instant now) {
		TransitionResult<InvoiceDiscountStatus, InvoiceDiscountLifecycle.Event> result = PromotionRecords
			.apply(InvoiceDiscountLifecycle.TABLE, discount.getStatus(), event, actor, context);
		discount.recordReleased(result.to(), reason, now);
		UUID promotionId = discount.getPromotionId();
		if (result.sideEffects().contains(InvoiceDiscountLifecycle.GIVE_BACK_USE)) {
			if (promotionId != null) {
				this.counters.giveBackUse(promotionId, discount.getPayerCustomerId());
			}
			else {
				this.reservations.unreserve(discount);
			}
		}
		return result;
	}

	/** Step 7: the history of the released discounts. */
	@Transactional(propagation = Propagation.MANDATORY)
	void recordHistory(List<Released> released, DiscountReleaseReason reason, Actor actor) {
		for (Released one : released) {
			this.records.recordTransition(InvoiceDiscountLifecycle.RECORD_TYPE, one.discount().id(), one.result(),
					PromotionRecords.sourceOf(actor), reason.name());
		}
	}

	private record Uses(UUID promotionId, UUID customerId) {

	}

}
