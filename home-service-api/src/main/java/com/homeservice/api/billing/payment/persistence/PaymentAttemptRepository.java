package com.homeservice.api.billing.payment.persistence;

import java.time.Instant;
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

	/** How many attempts were started through this payment link, on any intent. */
	long countByPaymentLinkId(UUID paymentLinkId);

	/** How many attempts of the intent were started through a payment link, any link. */
	long countByIntentIdAndPaymentLinkIdIsNotNull(UUID intentId);

	/** The pseudonyms of the different phone numbers that attempts through this link prompted. */
	@Query("""
			select distinct a.phoneNumberPseudonym from PaymentAttemptEntity a
			where a.paymentLinkId = :paymentLinkId and a.phoneNumberPseudonym is not null
			""")
	List<byte[]> findPhoneNumberPseudonymsByPaymentLinkId(UUID paymentLinkId);

	/** When the attempts that prompted this phone number after {@code since} started, oldest first. */
	@Query("""
			select a.createdAt from PaymentAttemptEntity a
			where a.phoneNumberPseudonym = :pseudonym and a.createdAt > :since order by a.createdAt
			""")
	List<Instant> findStartsByPhoneNumberPseudonymSince(byte[] pseudonym, Instant since);

	/**
	 * The ID of the attempt's intent, without loading the attempt: a caller that locks the intent and
	 * then the attempt reads this first, so no stale copy of the attempt is held before the locks.
	 */
	@Query("select a.intentId from PaymentAttemptEntity a where a.id = :id")
	Optional<UUID> findIntentIdById(UUID id);

	/** The attempt, locked until the transaction ends. Lock its intent first. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select a from PaymentAttemptEntity a where a.id = :id")
	Optional<PaymentAttemptEntity> lockById(UUID id);

}
