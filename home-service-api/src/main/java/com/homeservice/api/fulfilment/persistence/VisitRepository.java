package com.homeservice.api.fulfilment.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Visit records of the current market. */
public interface VisitRepository extends JpaRepository<VisitEntity, UUID> {

	Optional<VisitEntity> findByOccurrenceId(UUID occurrenceId);

	/** The visit of an occurrence, locked (PESSIMISTIC_WRITE) and read again under the lock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select v from VisitEntity v where v.occurrenceId = :occurrenceId")
	Optional<VisitEntity> lockByOccurrenceId(@Param("occurrenceId") UUID occurrenceId);

}
