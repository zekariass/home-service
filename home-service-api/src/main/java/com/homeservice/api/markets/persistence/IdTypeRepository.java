package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** The current market's ID types. */
public interface IdTypeRepository extends JpaRepository<IdTypeEntity, UUID> {

	@EntityGraph(attributePaths = "names")
	List<IdTypeEntity> findByActiveTrueOrderBySortOrder();

}
