package com.homeservice.api.fulfilment.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Ratings of the current market. */
public interface RatingRepository extends JpaRepository<RatingEntity, UUID> {

	/** The visit's rating; at most one per occurrence (a unique constraint). */
	Optional<RatingEntity> findByOccurrenceId(UUID occurrenceId);

	/** A rating, locked (PESSIMISTIC_WRITE) and read again under the lock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from RatingEntity r where r.id = :id")
	Optional<RatingEntity> lockById(@Param("id") UUID id);

}
