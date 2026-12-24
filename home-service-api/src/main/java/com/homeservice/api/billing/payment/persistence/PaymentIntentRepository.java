package com.homeservice.api.billing.payment.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Payment intents of the current market (scoped by Hibernate). */
public interface PaymentIntentRepository extends JpaRepository<PaymentIntentEntity, UUID> {

	/** The intent, locked until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from PaymentIntentEntity i where i.id = :id")
	Optional<PaymentIntentEntity> lockById(UUID id);

}
