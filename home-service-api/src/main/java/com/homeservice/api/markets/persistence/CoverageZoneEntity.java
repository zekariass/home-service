package com.homeservice.api.markets.persistence;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A coverage zone: a service area of a city (Design §13.4, §15.4). Market-scoped.
 * <p>
 * The {@code boundary} polygon (PostGIS {@code geometry(MultiPolygon, 4326)}) is deliberately not
 * mapped: the application only asks PostGIS which zones cover a point
 * ({@link CoverageZoneRepository#findIdsCovering}), so no JTS or Hibernate Spatial dependency is
 * needed. Zones are therefore written with SQL (seed migrations, and {@code MarketGeographyService}
 * for Admin, markets.yaml createAdminCoverageZone) and this entity has no public constructor.
 */
@Entity
@Table(name = "coverage_zones")
public class CoverageZoneEntity extends MarketScopedEntity {

	@Column(name = "city_id", nullable = false, updatable = false)
	private @Nullable UUID cityId;

	/** English reference name, unique within the city. */
	@Column(name = "name", nullable = false)
	private String name;

	/** Whether the zone is a placeholder rather than a real operating area. */
	@Column(name = "illustrative", nullable = false)
	private boolean illustrative;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "coverage_zone_names", joinColumns = @JoinColumn(name = "coverage_zone_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	/** For JPA. */
	protected CoverageZoneEntity() {
		this.name = "";
	}

	public UUID getCityId() {
		return Objects.requireNonNull(cityId, "cityId");
	}

	public String getName() {
		return name;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

	public boolean isActive() {
		return active;
	}

	/** Names by language, in no particular order. */
	public Set<TranslatedName> getNames() {
		return Collections.unmodifiableSet(names);
	}

}
