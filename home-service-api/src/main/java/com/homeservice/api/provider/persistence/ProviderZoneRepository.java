package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProviderZoneRepository extends JpaRepository<ProviderZoneEntity, UUID> {

	List<ProviderZoneEntity> findByProviderIdOrderByCreatedAtAscIdAsc(UUID providerId);

	List<ProviderZoneEntity> findByProviderIdInOrderByCreatedAtAscIdAsc(Collection<UUID> providerIds);

}
