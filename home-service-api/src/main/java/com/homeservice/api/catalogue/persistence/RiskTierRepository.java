package com.homeservice.api.catalogue.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Risk tiers of the current market (scoped by Hibernate, like every market-scoped repository). */
public interface RiskTierRepository extends JpaRepository<RiskTierEntity, UUID> {

	@EntityGraph(attributePaths = "names")
	List<RiskTierEntity> findAllByOrderBySortOrderAscCodeAsc();

	@EntityGraph(attributePaths = "names")
	Optional<RiskTierEntity> findByCode(String code);

	@EntityGraph(attributePaths = "names")
	List<RiskTierEntity> findByIdIn(List<UUID> ids);

}
