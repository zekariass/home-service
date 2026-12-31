package com.homeservice.api.fulfilment.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Check-ins of the current market. */
public interface CheckInRepository extends JpaRepository<CheckInEntity, UUID> {

	Optional<CheckInEntity> findByVisitId(UUID visitId);

}
