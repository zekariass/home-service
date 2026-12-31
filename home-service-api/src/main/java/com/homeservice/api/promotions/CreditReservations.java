package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.promotions.persistence.InvoiceDiscountEntity;
import com.homeservice.api.promotions.persistence.PromotionCounters;
import com.homeservice.api.promotions.persistence.PromotionCounters.GrantShare;
import com.homeservice.api.promotions.persistence.ServiceCreditGrantEntity;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * What a SERVICE_CREDIT discount reserves of its payer's grants (promotions.yaml USAGE LIMITS): the
 * hold reserves parts of them (soonest expiry first, Q17), a release gives the parts back, and the
 * commit spends them; a grant with nothing left is then used up (ACTIVE -use-up-> EXHAUSTED). The
 * caller holds the payer's credit account (LOCK ORDER step 3) and has locked the discount rows
 * (step 5); this locks the grants after them, in ascending ID, each read again after its lock
 * ({@link PromotionRecords#lockFresh}).
 */
@Component
class CreditReservations {

	private final PromotionCounters counters;

	private final PromotionRecords records;

	private final EntityManager entityManager;

	CreditReservations(PromotionCounters counters, PromotionRecords records, EntityManager entityManager) {
		this.counters = counters;
		this.records = records;
		this.entityManager = entityManager;
	}

	/** A grant used up by a commit, for the history (step 7). */
	record UsedUp(ServiceCreditGrantEntity grant,
			TransitionResult<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event> result) {

	}

	/**
	 * Locks the grants these credit discounts reserve, in ascending grant ID (LOCK ORDER step 5,
	 * after the discount rows).
	 * @return the grants by ID
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Map<UUID, ServiceCreditGrantEntity> lockGrants(Collection<UUID> creditDiscountIds) {
		TreeSet<UUID> grantIds = new TreeSet<>();
		this.counters.grantsOf(creditDiscountIds).values().forEach(shares -> shares.forEach(share -> grantIds.add(share.grantId())));
		Map<UUID, ServiceCreditGrantEntity> locked = new LinkedHashMap<>();
		for (UUID grantId : grantIds) {
			ServiceCreditGrantEntity grant = PromotionRecords.lockFresh(this.entityManager, ServiceCreditGrantEntity.class,
					grantId);
			if (grant != null) {
				locked.put(grantId, grant);
			}
		}
		return locked;
	}

	/**
	 * Reserves the shares of the grants for the new HELD discount: each grant is locked (ascending
	 * ID) and holds its part. The caller read the grants after taking the credit account's lock.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	void reserve(InvoiceDiscountEntity discount, List<GrantShare> shares, Instant now) {
		String currency = discount.getAmount().currency();
		Money total = Money.zero(currency);
		for (GrantShare share : shares) {
			total = total.plus(Money.of(share.amount(), currency));
		}
		if (shares.isEmpty() || !total.equals(discount.getAmount())) {
			throw new IllegalArgumentException("The reservations of discount " + discount.id() + " miss its amount");
		}
		this.counters.insertGrantShares(discount.id(), currency, shares, now);
		for (GrantShare share : shares.stream().sorted(Comparator.comparing(GrantShare::grantId)).toList()) {
			grant(share).hold(Money.of(share.amount(), currency));
		}
	}

	/** Gives back what the released credit discount reserved (its grants are locked). */
	@Transactional(propagation = Propagation.MANDATORY)
	void unreserve(InvoiceDiscountEntity discount) {
		String currency = discount.getAmount().currency();
		for (GrantShare share : sharesOf(discount)) {
			grant(share).release(Money.of(share.amount(), currency));
		}
	}

	/**
	 * Spends what the committed credit discount reserved (its grants are locked); each grant with
	 * nothing left is used up.
	 * @return the grants used up, whose history the caller records last (step 7)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	List<UsedUp> spend(InvoiceDiscountEntity discount) {
		String currency = discount.getAmount().currency();
		List<UsedUp> usedUp = new ArrayList<>();
		for (GrantShare share : sharesOf(discount)) {
			ServiceCreditGrantEntity grant = grant(share);
			grant.spend(Money.of(share.amount(), currency));
			if (grant.getRemaining().isZero()) {
				TransitionResult<ServiceCreditGrantStatus, ServiceCreditGrantLifecycle.Event> result = PromotionRecords
					.apply(ServiceCreditGrantLifecycle.TABLE, grant.getStatus(), ServiceCreditGrantLifecycle.Event.USE_UP,
							PromotionRecords.system(), new ServiceCreditGrantLifecycle.Context(false, true));
				grant.recordUsedUp(result.to());
				usedUp.add(new UsedUp(grant, result));
			}
		}
		return usedUp;
	}

	/** Step 7: the history of the grants used up. */
	@Transactional(propagation = Propagation.MANDATORY)
	void recordUsedUp(List<UsedUp> usedUp) {
		for (UsedUp one : usedUp) {
			this.records.recordTransition(ServiceCreditGrantLifecycle.RECORD_TYPE, one.grant().id(), one.result(),
					PromotionRecords.BILLING_SOURCE, null);
		}
	}

	/** The grant IDs the discount reserves, in ascending ID. */
	@Transactional(propagation = Propagation.MANDATORY)
	List<UUID> grantIdsOf(InvoiceDiscountEntity discount) {
		return sharesOf(discount).stream().map(GrantShare::grantId).toList();
	}

	private List<GrantShare> sharesOf(InvoiceDiscountEntity discount) {
		return this.counters.grantsOf(List.of(discount.id())).getOrDefault(discount.id(), List.of());
	}

	private ServiceCreditGrantEntity grant(GrantShare share) {
		return Objects.requireNonNull(
				PromotionRecords.lockFresh(this.entityManager, ServiceCreditGrantEntity.class, share.grantId()),
				"grant " + share.grantId());
	}

}
