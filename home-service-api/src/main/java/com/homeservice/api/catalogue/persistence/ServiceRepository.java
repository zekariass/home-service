package com.homeservice.api.catalogue.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Services of the current market. */
public interface ServiceRepository extends JpaRepository<ServiceEntity, UUID> {

	@EntityGraph(attributePaths = { "texts", "models" })
	Optional<ServiceEntity> findByCode(String code);

	boolean existsByCode(String code);

	/** Active services of active categories, by category order, then service order and code. */
	@EntityGraph(attributePaths = { "texts", "models" })
	@Query("""
			select s from ServiceEntity s, CategoryEntity c
			where c.id = s.categoryId and s.active = true and c.active = true
			order by c.sortOrder, c.code, s.sortOrder, s.code""")
	List<ServiceEntity> findActiveInActiveCategories();

}
