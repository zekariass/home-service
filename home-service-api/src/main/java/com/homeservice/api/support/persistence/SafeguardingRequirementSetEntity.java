package com.homeservice.api.support.persistence;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A requirement set of a risk tier, or of one service (an override). Seeded, read only. */
@Entity
@Table(name = "safeguarding_requirement_sets")
public class SafeguardingRequirementSetEntity extends MarketScopedEntity {

	@Column(name = "risk_tier_code", updatable = false)
	private @Nullable String riskTierCode;

	@Column(name = "service_code", updatable = false)
	private @Nullable String serviceCode;

	@Column(name = "illustrative", nullable = false, updatable = false)
	private boolean illustrative;

	protected SafeguardingRequirementSetEntity() {
	}

	public UUID id() {
		return Objects.requireNonNull(getId());
	}

	public @Nullable String getRiskTierCode() {
		return riskTierCode;
	}

	public @Nullable String getServiceCode() {
		return serviceCode;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

}
