package com.homeservice.api.catalogue.persistence;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A risk tier (Design §3.2). Market-scoped. Written by seed migrations; which checks a tier
 * requires is provider vetting's configuration, not stored here.
 */
@Entity
@Table(name = "risk_tiers")
public class RiskTierEntity extends MarketScopedEntity {

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "risk_tier_names", joinColumns = @JoinColumn(name = "risk_tier_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	/** For JPA. */
	protected RiskTierEntity() {
		this.code = "";
	}

	public RiskTierEntity(String code, int sortOrder, Set<TranslatedName> names) {
		this.code = Objects.requireNonNull(code, "code");
		this.sortOrder = sortOrder;
		this.names = new LinkedHashSet<>(names);
	}

	public String getCode() {
		return code;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public Set<TranslatedName> getNames() {
		return Collections.unmodifiableSet(names);
	}

}
