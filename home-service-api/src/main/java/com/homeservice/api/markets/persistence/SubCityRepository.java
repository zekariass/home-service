package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Sub-cities of the current market. */
public interface SubCityRepository extends JpaRepository<SubCityEntity, UUID> {

	@EntityGraph(attributePaths = "names")
	List<SubCityEntity> findByCityIdAndActiveTrueOrderByName(UUID cityId);

	/** Every sub-city of the city, active or not, by name (markets.yaml listAdminSubCities). */
	@EntityGraph(attributePaths = "names")
	List<SubCityEntity> findByCityIdOrderByName(UUID cityId);

	/** The city's sub-city with this English reference name, unique in the city. */
	Optional<SubCityEntity> findByCityIdAndName(UUID cityId, String name);

}
