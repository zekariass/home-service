package com.homeservice.api.booking.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

/** Offers of the current market (scoped by Hibernate). */
public interface OfferRepository extends JpaRepository<OfferEntity, UUID> {

	boolean existsByReference(String reference);

	Optional<OfferEntity> findByRequestId(UUID requestId);

	/** The offer's request, without loading the offer (so it can be locked first, then the offer). */
	@Query("select o.requestId from OfferEntity o where o.id = :id")
	Optional<UUID> findRequestId(UUID id);

	List<OfferEntity> findByRequestIdIn(Collection<UUID> requestIds);

	/** The offer, locked until the transaction ends (after its request, see {@link RequestRepository#lockById}). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from OfferEntity o where o.id = :id")
	Optional<OfferEntity> lockById(UUID id);

	/** The request's offer, locked until the transaction ends (after the request). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from OfferEntity o where o.requestId = :requestId")
	Optional<OfferEntity> lockByRequestId(UUID requestId);

}
