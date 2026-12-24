package com.homeservice.api.catalogue.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Service categories of the current market. */
public interface CategoryRepository extends JpaRepository<CategoryEntity, UUID> {

	@EntityGraph(attributePaths = "texts")
	List<CategoryEntity> findByActiveTrueOrderBySortOrderAscCodeAsc();

	@EntityGraph(attributePaths = "texts")
	Optional<CategoryEntity> findByCode(String code);

	boolean existsByCode(String code);

	List<CategoryEntity> findByIdIn(List<UUID> ids);

}
