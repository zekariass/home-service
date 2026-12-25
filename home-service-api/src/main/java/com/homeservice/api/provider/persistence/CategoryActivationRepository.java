package com.homeservice.api.provider.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CategoryActivationRepository extends JpaRepository<CategoryActivationEntity, UUID> {

	List<CategoryActivationEntity> findByProviderIdOrderByActivatedAtAscIdAsc(UUID providerId);

	List<CategoryActivationEntity> findByProviderIdInOrderByActivatedAtAscIdAsc(Collection<UUID> providerIds);

	@Query("select distinct a.providerId from CategoryActivationEntity a where a.active and a.categoryCode = :categoryCode")
	List<UUID> findActiveProviderIds(@Param("categoryCode") String categoryCode);

}
