package com.homeservice.api.markets;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.persistence.CoverageZoneEntity;
import com.homeservice.api.markets.persistence.CoverageZoneRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: the current market's coverage zones (Design §13.4, §15.4), and which of them
 * cover a point. Works in the caller's {@link MarketScope}.
 */
@Service
public class CoverageService {

	private final CoverageZoneRepository zones;

	CoverageService(CoverageZoneRepository zones) {
		this.zones = zones;
	}

	/** The current market's active zones, ordered by name. */
	@Transactional(readOnly = true)
	public List<CoverageZoneView> findActiveZones() {
		MarketScope.require();
		return zones.findByActiveTrueOrderByName().stream().map(MarketViews::of).toList();
	}

	/**
	 * The current market's active zones that cover the point, smallest first. A point on a zone's
	 * boundary is covered; edges are straight lines in longitude and latitude, as drawn on a map.
	 * Empty when the market does not serve the point.
	 */
	@Transactional(readOnly = true)
	public List<CoverageZoneView> findZonesCovering(GeoPoint point) {
		UUID marketId = MarketScope.require();
		List<UUID> ids = zones.findIdsCovering(marketId, point.latitude(), point.longitude())
			.stream()
			.map(UUID::fromString)
			.toList();
		if (ids.isEmpty()) {
			return List.of();
		}
		Map<UUID, CoverageZoneEntity> found = zones.findByIdIn(ids)
			.stream()
			.collect(Collectors.toMap(zone -> Objects.requireNonNull(zone.getId()), Function.identity()));
		return ids.stream().filter(found::containsKey).map(found::get).map(MarketViews::of).toList();
	}

	/**
	 * The zone a point resolves to: the smallest active zone that covers it.
	 * <p>
	 * OPEN-QUESTION (P0.13 PR, "coverage zones"): whether zones may overlap is not decided; until it
	 * is, the smallest covering zone wins.
	 */
	@Transactional(readOnly = true)
	public Optional<CoverageZoneView> findCoveringZone(GeoPoint point) {
		return findZonesCovering(point).stream().findFirst();
	}

}
