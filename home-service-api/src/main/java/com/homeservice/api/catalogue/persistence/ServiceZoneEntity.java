package com.homeservice.api.catalogue.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A coverage zone a service is available in (Design §5.1). Market-scoped; the database refuses a
 * zone of another market (composite foreign key).
 */
@Entity
@Table(name = "service_zones")
public class ServiceZoneEntity extends MarketScopedEntity {

	@Column(name = "service_id", nullable = false, updatable = false)
	private @Nullable UUID serviceId;

	@Column(name = "coverage_zone_id", nullable = false, updatable = false)
	private @Nullable UUID coverageZoneId;

	/** For JPA. */
	protected ServiceZoneEntity() {
	}

	public ServiceZoneEntity(UUID serviceId, UUID coverageZoneId) {
		this.serviceId = Objects.requireNonNull(serviceId, "serviceId");
		this.coverageZoneId = Objects.requireNonNull(coverageZoneId, "coverageZoneId");
	}

	public UUID getServiceId() {
		return Objects.requireNonNull(serviceId, "serviceId");
	}

	public UUID getCoverageZoneId() {
		return Objects.requireNonNull(coverageZoneId, "coverageZoneId");
	}

}
