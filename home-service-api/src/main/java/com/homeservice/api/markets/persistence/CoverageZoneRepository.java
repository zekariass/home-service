package com.homeservice.api.markets.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;

/** Coverage zones of the current market. */
public interface CoverageZoneRepository extends JpaRepository<CoverageZoneEntity, UUID> {

	/**
	 * IDs of the market's active zones whose boundary covers the point (a point on the boundary
	 * counts; edges are straight lines in longitude and latitude), smallest zone first by true area
	 * in square metres. Native SQL, because the boundary is a PostGIS geometry, so it filters on the
	 * market itself. IDs are returned as text to keep the native result mapping trivial.
	 */
	@NativeQuery("""
			select cast(z.id as varchar) from coverage_zones z
			where z.market_id = :marketId and z.active
			  and ST_Covers(z.boundary, ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326))
			order by ST_Area(cast(z.boundary as geography)), z.id""")
	List<String> findIdsCovering(UUID marketId, double latitude, double longitude);

	@EntityGraph(attributePaths = "names")
	List<CoverageZoneEntity> findByIdIn(Collection<UUID> ids);

	@EntityGraph(attributePaths = "names")
	List<CoverageZoneEntity> findByActiveTrueOrderByName();

	/** Every zone, active or not, by name (markets.yaml listAdminCoverageZones). */
	@EntityGraph(attributePaths = "names")
	List<CoverageZoneEntity> findAllByOrderByName();

	/** Every zone of the city, active or not, by name. */
	@EntityGraph(attributePaths = "names")
	List<CoverageZoneEntity> findByCityIdOrderByName(UUID cityId);

}
