package com.homeservice.api.provider.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Provider availabilities of the current market. */
public interface ProviderAvailabilityRepository extends JpaRepository<ProviderAvailabilityEntity, UUID> {

	Optional<ProviderAvailabilityEntity> findByProviderId(UUID providerId);

}
