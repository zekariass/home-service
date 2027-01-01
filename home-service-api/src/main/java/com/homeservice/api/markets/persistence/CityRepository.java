package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Cities of the current market. Like every repository of a market-scoped entity, it needs no
 * market parameter: Hibernate restricts each query to {@code MarketScope}'s current market.
 */
public interface CityRepository extends JpaRepository<CityEntity, UUID> {

	@EntityGraph(attributePaths = "names")
	List<CityEntity> findByActiveTrueOrderByName();

	boolean existsByIdAndActiveTrue(UUID id);

	/** Every city, active or not, by name (markets.yaml listAdminCities). */
	@EntityGraph(attributePaths = "names")
	List<CityEntity> findAllByOrderByName();

	/** The city with this English reference name, unique in the market. */
	Optional<CityEntity> findByName(String name);

}
