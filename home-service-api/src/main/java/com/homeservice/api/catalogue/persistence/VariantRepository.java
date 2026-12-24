package com.homeservice.api.catalogue.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Service variants of the current market. */
public interface VariantRepository extends JpaRepository<VariantEntity, UUID> {

	@EntityGraph(attributePaths = "texts")
	List<VariantEntity> findByServiceIdOrderBySortOrderAscCodeAsc(UUID serviceId);

	boolean existsByServiceIdAndCode(UUID serviceId, String code);

}
