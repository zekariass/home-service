package com.homeservice.api.billing.payment.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Payment attempts of the current market (scoped by Hibernate). */
public interface PaymentAttemptRepository extends JpaRepository<PaymentAttemptEntity, UUID> {

	Optional<PaymentAttemptEntity> findByIntentIdAndIdempotencyKey(UUID intentId, String idempotencyKey);

	List<PaymentAttemptEntity> findByIntentIdOrderByCreatedAtAscIdAsc(UUID intentId);

	long countByIntentId(UUID intentId);

	/** The attempt, locked until the transaction ends. Lock its intent first. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from PaymentAttemptEntity a where a.id = :id")
	Optional<PaymentAttemptEntity> lockById(UUID id);

}
