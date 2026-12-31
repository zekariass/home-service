package com.homeservice.api.fulfilment.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** GPS fixes of the current market. */
public interface GpsFixRepository extends JpaRepository<GpsFixEntity, UUID> {

	/** A visit's fixes, oldest first. */
	List<GpsFixEntity> findByVisitIdOrderByReceivedAtAscIdAsc(UUID visitId);

}
