package com.homeservice.api.billing.payment.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Checkout Idempotency-Keys of the current market (scoped by Hibernate). */
public interface PaymentIdempotencyKeyRepository extends JpaRepository<PaymentIdempotencyKeyEntity, UUID> {

	Optional<PaymentIdempotencyKeyEntity> findByCallerAndOperationAndIdempotencyKey(String caller, String operation,
			String idempotencyKey);

	Optional<PaymentIdempotencyKeyEntity> findByAttemptId(UUID attemptId);

}
