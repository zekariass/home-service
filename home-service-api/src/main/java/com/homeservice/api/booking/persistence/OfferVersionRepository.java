package com.homeservice.api.booking.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.homeservice.api.booking.OfferStatus;

/** Offer versions of the current market (scoped by Hibernate). */
public interface OfferVersionRepository extends JpaRepository<OfferVersionEntity, UUID> {

	/** An offer's versions, newest first. */
	List<OfferVersionEntity> findByOfferIdOrderByNumberDesc(UUID offerId);

	/** The version's offer, without loading the version (so the request and offer can be locked first). */
	@Query("select v.offerId from OfferVersionEntity v where v.id = :id")
	Optional<UUID> findOfferId(UUID id);

	Optional<OfferVersionEntity> findByOfferIdAndNumber(UUID offerId, int number);

	Optional<OfferVersionEntity> findByOfferIdAndStatus(UUID offerId, OfferStatus status);

	/** The offers among these that have a version that was sent. */
	@Query("select distinct v.offerId from OfferVersionEntity v where v.offerId in :offerIds and v.sentAt is not null")
	List<UUID> findSentOfferIds(Collection<UUID> offerIds);

	@Query("select coalesce(max(v.number), 0) from OfferVersionEntity v where v.offerId = :offerId")
	int highestNumber(UUID offerId);

}
