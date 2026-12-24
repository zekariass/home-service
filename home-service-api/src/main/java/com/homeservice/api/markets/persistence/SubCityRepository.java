package com.homeservice.api.markets.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/** Sub-cities of the current market. */
public interface SubCityRepository extends JpaRepository<SubCityEntity, UUID> {

	@EntityGraph(attributePaths = "names")
	List<SubCityEntity> findByCityIdAndActiveTrueOrderByName(UUID cityId);

}
