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
	 * counts), smallest zone first. Native SQL, because the boundary is a PostGIS geography, so it
	 * filters on the market itself. IDs are returned as text to keep the native result mapping
	 * trivial.
	 */
	@NativeQuery("""
			select cast(z.id as varchar) from coverage_zones z
			where z.market_id = :marketId and z.active
			  and ST_Covers(z.boundary, cast(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326) as geography))
			order by ST_Area(z.boundary), z.id""")
	List<String> findIdsCovering(UUID marketId, double latitude, double longitude);

	@EntityGraph(attributePaths = "names")
	List<CoverageZoneEntity> findByIdIn(Collection<UUID> ids);

	@EntityGraph(attributePaths = "names")
	List<CoverageZoneEntity> findByActiveTrueOrderByName();

}
