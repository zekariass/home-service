package com.homeservice.api.fulfilment.persistence;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Completion photo consents of the current market. */
public interface PhotoConsentRepository extends JpaRepository<PhotoConsentEntity, UUID> {

	Optional<PhotoConsentEntity> findByOccurrenceId(UUID occurrenceId);

	/** The occurrence's consent, locked (PESSIMISTIC_WRITE) and read again under the lock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from PhotoConsentEntity c where c.occurrenceId = :occurrenceId")
	Optional<PhotoConsentEntity> lockByOccurrenceId(@Param("occurrenceId") UUID occurrenceId);

}
