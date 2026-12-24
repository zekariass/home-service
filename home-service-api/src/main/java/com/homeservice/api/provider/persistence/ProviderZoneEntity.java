package com.homeservice.api.provider.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A coverage zone a provider prefers or covers (Design §7.2, §8.1). */
@Entity
@Table(name = "provider_zones")
public class ProviderZoneEntity extends MarketScopedEntity {

	/** PREFERRED: the provider's stated preference. COVERAGE: the area staff set for assignment. */
	public enum Kind {

		PREFERRED, COVERAGE

	}

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, updatable = false)
	private Kind kind;

	@Column(name = "coverage_zone_id", nullable = false, updatable = false)
	private UUID coverageZoneId;

	protected ProviderZoneEntity() {
		this.providerId = new UUID(0, 0);
		this.kind = Kind.PREFERRED;
		this.coverageZoneId = new UUID(0, 0);
	}

	public ProviderZoneEntity(UUID providerId, Kind kind, UUID coverageZoneId) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.kind = Objects.requireNonNull(kind, "kind");
		this.coverageZoneId = Objects.requireNonNull(coverageZoneId, "coverageZoneId");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public Kind getKind() {
		return kind;
	}

	public UUID getCoverageZoneId() {
		return coverageZoneId;
	}

}
