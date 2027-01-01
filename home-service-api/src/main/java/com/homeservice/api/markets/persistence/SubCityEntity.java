package com.homeservice.api.markets.persistence;

import java.util.Collection;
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

/** A sub-city (kifle ketema) of a city (Design §13.2). Market-scoped. */
@Entity
@Table(name = "sub_cities")
public class SubCityEntity extends MarketScopedEntity {

	@Column(name = "city_id", nullable = false, updatable = false)
	private @Nullable UUID cityId;

	/** English reference name, unique within the city. */
	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "active", nullable = false)
	private boolean active;

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "sub_city_names", joinColumns = @JoinColumn(name = "sub_city_id"))
	private Set<TranslatedName> names = new LinkedHashSet<>();

	/** For JPA. */
	protected SubCityEntity() {
		this.name = "";
	}

	public SubCityEntity(UUID cityId, String name, boolean active) {
		this.cityId = Objects.requireNonNull(cityId, "cityId");
		this.name = Objects.requireNonNull(name, "name");
		this.active = active;
	}

	public UUID getCityId() {
		return Objects.requireNonNull(cityId, "cityId");
	}

	public String getName() {
		return name;
	}

	public boolean isActive() {
		return active;
	}

	public void rename(String name) {
		this.name = Objects.requireNonNull(name, "name");
	}

	/** Serves the sub-city again (markets.yaml updateAdminSubCity). */
	public void activate() {
		this.active = true;
	}

	/** Stops serving the sub-city (markets.yaml updateAdminSubCity). */
	public void deactivate() {
		this.active = false;
	}

	/** Replaces every translated name. */
	public void replaceNames(Collection<TranslatedName> translated) {
		names.clear();
		names.addAll(translated);
	}

	/** Names by language, in no particular order. */
	public Set<TranslatedName> getNames() {
		return Collections.unmodifiableSet(names);
	}

	/** Sets the name in a language, replacing any earlier one. */
	public void putName(TranslatedName translated) {
		names.removeIf(existing -> existing.getLanguageCode().equals(translated.getLanguageCode()));
		names.add(translated);
	}

}
