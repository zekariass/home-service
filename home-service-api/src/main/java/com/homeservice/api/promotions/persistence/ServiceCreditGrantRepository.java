package com.homeservice.api.promotions.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.promotions.ServiceCreditSource;

/** The market's service credit grants (every query is scoped to the current market). */
public interface ServiceCreditGrantRepository extends JpaRepository<ServiceCreditGrantEntity, UUID> {

	/** The customer's grants, newest first. */
	List<ServiceCreditGrantEntity> findByCustomerIdOrderByIdDesc(UUID customerId);

	/**
	 * The customer's spendable grants in the currency: ACTIVE, before their expiry, with something
	 * not held; soonest expiry first, then oldest (promotions.yaml Q17). A plain read: the caller
	 * holds the credit account's lock.
	 */
	@Query("""
			select g from ServiceCreditGrantEntity g
			where g.customerId = :customerId and g.amount.currency = :currency
			  and g.status = com.homeservice.api.promotions.ServiceCreditGrantStatus.ACTIVE and g.expiresAt > :now
			  and g.remaining.amount > g.held.amount
			order by g.expiresAt, g.id
			""")
	List<ServiceCreditGrantEntity> findSpendable(UUID customerId, String currency, Instant now);

	/** The grant a published-API key made, if any. */
	Optional<ServiceCreditGrantEntity> findBySourceAndIdempotencyKey(ServiceCreditSource source, String idempotencyKey);

}
