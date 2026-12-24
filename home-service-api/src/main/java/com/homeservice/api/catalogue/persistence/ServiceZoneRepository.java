package com.homeservice.api.catalogue.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Zone availability of the current market's services. */
public interface ServiceZoneRepository extends JpaRepository<ServiceZoneEntity, UUID> {

	List<ServiceZoneEntity> findByServiceIdOrderByCoverageZoneId(UUID serviceId);

	List<ServiceZoneEntity> findByCoverageZoneId(UUID coverageZoneId);

}
