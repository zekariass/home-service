package com.homeservice.api.catalogue.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Inclusions and exclusions of the current market's services. */
public interface ScopeItemRepository extends JpaRepository<ScopeItemEntity, UUID> {

	@EntityGraph(attributePaths = "names")
	List<ScopeItemEntity> findByServiceIdOrderBySortOrderAscCodeAsc(UUID serviceId);

}
